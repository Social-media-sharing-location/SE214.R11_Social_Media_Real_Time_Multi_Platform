package com.socialapp.media.service;

import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.media.entity.MediaFile;
import com.socialapp.media.entity.MediaPurpose;
import com.socialapp.media.privatecontent.PostMediaAccessClient;
import com.socialapp.media.repository.MediaFileRepository;
import com.socialapp.media.storage.ObjectStorageClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminProposalMediaAccessTest {

    private ObjectStorageClient storage;
    private MediaFileRepository repository;
    private PostMediaAccessClient postAccess;
    private MediaService service;

    @BeforeEach
    void setUp() {
        storage = mock(ObjectStorageClient.class);
        repository = mock(MediaFileRepository.class);
        postAccess = mock(PostMediaAccessClient.class);
        service = new MediaService(storage, repository, postAccess);
        ReflectionTestUtils.setField(service, "privateBucket", "private-bucket");
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    private MediaFile privatePostMedia(String id, String ownerId) {
        return MediaFile.builder()
                .id(id)
                .ownerId(ownerId)
                .objectKey("POST/" + id)
                .storageBucket("private-bucket")
                .url("/api/media/" + id + "/content/media.jpg")
                .contentType("image/jpeg")
                .purpose(MediaPurpose.POST)
                .sizeBytes(4L)
                .createdAt(Instant.now())
                .build();
    }

    @Test
    void adminCanReadMetadataAndContentOfPendingProposalImage() throws Exception {
        MediaFile file = privatePostMedia("m-prop-1", "proposer-user");
        when(repository.findById("m-prop-1")).thenReturn(Optional.of(file));
        when(postAccess.canRead(file.getUrl(), "proposer-user", "admin-user")).thenReturn(false);
        when(postAccess.isProposalImage("m-prop-1")).thenReturn(true);
        when(storage.getObject("private-bucket", "POST/m-prop-1"))
                .thenReturn(new ByteArrayInputStream(new byte[]{1, 2, 3, 4}));

        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));

        var meta = service.get("m-prop-1");
        assertThat(meta.id()).isEqualTo("m-prop-1");
        assertThat(meta.url()).isEqualTo(file.getUrl());

        var content = service.content("m-prop-1", "admin-user");
        assertThat(content.size()).isEqualTo(4L);
        verify(postAccess, org.mockito.Mockito.times(2)).canRead(file.getUrl(), "proposer-user", "admin-user");
        verify(postAccess, org.mockito.Mockito.times(2)).isProposalImage("m-prop-1");
    }

    @Test
    void adminReadingRegularVisibleImageChecksCanReadFirstAndSkipsProposalFallback() {
        MediaFile file = privatePostMedia("m-pub-1", "alice");
        when(repository.findById("m-pub-1")).thenReturn(Optional.of(file));
        when(postAccess.canRead(file.getUrl(), "alice", "admin-user")).thenReturn(true);

        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));

        var meta = service.get("m-pub-1");
        assertThat(meta.id()).isEqualTo("m-pub-1");
        verify(postAccess).canRead(file.getUrl(), "alice", "admin-user");
        verify(postAccess, never()).isProposalImage("m-pub-1");
    }

    @Test
    void adminStillCannotBypassAclForNonProposalPrivatePostImage() {
        MediaFile file = privatePostMedia("m-priv-1", "alice");
        when(repository.findById("m-priv-1")).thenReturn(Optional.of(file));
        when(postAccess.isProposalImage("m-priv-1")).thenReturn(false);
        when(postAccess.canRead(file.getUrl(), "alice", "admin-user")).thenReturn(false);

        CurrentUserContext.setForTests("admin-user", List.of("ADMIN"));

        assertThatThrownBy(() -> service.get("m-priv-1"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void regularUserNeverUsesAdminProposalBypass() {
        MediaFile file = privatePostMedia("m-prop-2", "proposer-user");
        when(repository.findById("m-prop-2")).thenReturn(Optional.of(file));
        when(postAccess.canRead(file.getUrl(), "proposer-user", "other-user")).thenReturn(false);

        CurrentUserContext.setForTests("other-user", List.of("USER"));

        assertThatThrownBy(() -> service.get("m-prop-2"))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(postAccess, never()).isProposalImage("m-prop-2");
    }
}
