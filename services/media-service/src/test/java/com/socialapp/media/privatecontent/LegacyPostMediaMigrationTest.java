package com.socialapp.media.privatecontent;

import com.socialapp.media.entity.MediaFile;
import com.socialapp.media.entity.MediaPurpose;
import com.socialapp.media.repository.MediaFileRepository;
import com.socialapp.media.storage.ObjectStorageClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LegacyPostMediaMigrationTest {
    static final String LEGACY_KEY = "POST/alice/7c1-holiday.png";
    static final String LEGACY_URL = "http://storage.test/social-media/" + LEGACY_KEY;
    static final String NEW_URL = "/api/media/m-1/content/media.png";
    static final byte[] BYTES = {1, 2, 3};

    /** In-memory buckets: "bucket/key" -> bytes. */
    Map<String, byte[]> objects;
    ObjectStorageClient storage;
    MediaFileRepository repository;
    PostMediaReferenceClient references;
    MediaFile legacy;

    @BeforeEach
    void setup() throws Exception {
        objects = new HashMap<>();
        objects.put("social-media/" + LEGACY_KEY, BYTES);
        storage = mock(ObjectStorageClient.class);
        when(storage.getObject(anyString(), anyString())).thenAnswer(call -> {
            byte[] bytes = objects.get(call.getArgument(0) + "/" + call.getArgument(1));
            if (bytes == null) throw new IllegalStateException("NoSuchKey");
            return new ByteArrayInputStream(bytes);
        });
        doAnswer(call -> {
            objects.put(call.getArgument(0) + "/" + call.getArgument(1), ((InputStream) call.getArgument(2)).readAllBytes());
            return null;
        }).when(storage).putObject(anyString(), anyString(), any(InputStream.class), anyLong(), anyString());
        doAnswer(call -> objects.remove(call.getArgument(0) + "/" + call.getArgument(1)))
                .when(storage).removeObject(anyString(), anyString());
        repository = mock(MediaFileRepository.class);
        references = mock(PostMediaReferenceClient.class);
        legacy = MediaFile.builder().id("m-1").ownerId("alice").purpose(MediaPurpose.POST).objectKey(LEGACY_KEY)
                .url(LEGACY_URL).contentType("image/png").sizeBytes(BYTES.length).build();
        when(repository.findLegacyPostMedia("post-private")).thenReturn(List.of(legacy));
        when(references.rewrite(LEGACY_URL, NEW_URL)).thenReturn(2);
    }

    LegacyPostMediaMigration migration(String mode) {
        return new LegacyPostMediaMigration(storage, repository, references, mode, "post-private", "social-media");
    }

    @Test
    void offByDefaultTouchesNothing() throws Exception {
        migration("").run(null);
        migration("OFF").run(null);
        verifyNoInteractions(storage, repository, references);
    }

    @Test
    void dryRunListsWithoutCopyingRewritingOrDeleting() throws Exception {
        migration("dry_run").run(null);
        verify(storage, never()).putObject(anyString(), anyString(), any(), anyLong(), anyString());
        verify(storage, never()).removeObject(anyString(), anyString());
        verifyNoInteractions(references);
        verify(repository, never()).save(any());
    }

    @Test
    void applyMovesBytesRewritesPostsThenRemovesThePublicCopy() throws Exception {
        migration("APPLY").run(null);

        assertThat(objects).containsOnlyKeys("post-private/POST/m-1");
        assertThat(objects.get("post-private/POST/m-1")).containsExactly(BYTES);
        assertThat(legacy.getUrl()).isEqualTo(NEW_URL).doesNotContain("alice", "holiday");
        assertThat(legacy.getStorageBucket()).isEqualTo("post-private");
        assertThat(legacy.getObjectKey()).isEqualTo("POST/m-1");
        InOrder order = inOrder(storage, references, repository);
        order.verify(storage).putObject(anyString(), anyString(), any(), anyLong(), anyString());
        order.verify(references).rewrite(LEGACY_URL, NEW_URL);
        order.verify(storage).removeObject("social-media", LEGACY_KEY);
        order.verify(repository).save(legacy);
    }

    @Test
    void corruptedCopyKeepsPublicOriginalAndPostsUnchanged() throws Exception {
        doAnswer(call -> {
            objects.put(call.getArgument(0) + "/" + call.getArgument(1), new byte[]{9, 9, 9});
            return null;
        }).when(storage).putObject(anyString(), anyString(), any(InputStream.class), anyLong(), anyString());

        assertThatThrownBy(() -> migration("APPLY").run(null)).isInstanceOf(IllegalStateException.class);

        assertThat(objects).containsOnlyKeys("social-media/" + LEGACY_KEY);
        verifyNoInteractions(references);
        verify(repository, never()).save(any());
        assertThat(legacy.getUrl()).isEqualTo(LEGACY_URL);
    }

    @Test
    void postServiceFailureKeepsPublicOriginalAndStopsStartup() {
        when(references.rewrite(LEGACY_URL, NEW_URL)).thenThrow(new IllegalStateException("post-service down"));

        assertThatThrownBy(() -> migration("APPLY").run(null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("rerun");

        assertThat(objects).containsKey("social-media/" + LEGACY_KEY);
        verify(repository, never()).save(any());
    }

    @Test
    void rerunAfterPublicCopyWasDeletedFinishesFromThePrivateCopy() throws Exception {
        objects.remove("social-media/" + LEGACY_KEY);
        objects.put("post-private/POST/m-1", BYTES);

        migration("APPLY").run(null);

        assertThat(legacy.getUrl()).isEqualTo(NEW_URL);
        verify(repository).save(legacy);
    }

    @Test
    void missingOriginalWithoutPrivateCopyIsReportedNotSkipped() {
        objects.clear();

        assertThatThrownBy(() -> migration("APPLY").run(null)).isInstanceOf(IllegalStateException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void sizeMismatchIsRejected() {
        legacy.setSizeBytes(99);

        assertThatThrownBy(() -> migration("APPLY").run(null)).isInstanceOf(IllegalStateException.class);
        assertThat(objects).containsOnlyKeys("social-media/" + LEGACY_KEY);
    }

    @Test
    void refusesWithoutSeparatePrivateBucketOrWithUnknownMode() {
        assertThatThrownBy(() -> new LegacyPostMediaMigration(storage, repository, references, "APPLY", "", "social-media").run(null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new LegacyPostMediaMigration(storage, repository, references, "APPLY", "social-media", "social-media").run(null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> migration("YES")).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(storage, references);
    }
}
