package com.socialapp.media.privatecontent;

import com.socialapp.media.entity.MediaFile;
import com.socialapp.media.entity.MediaPurpose;
import com.socialapp.media.repository.MediaFileRepository;
import com.socialapp.media.storage.MinioObjectStorageClient;
import io.minio.MinioClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Runs the legacy move against a real MinIO and checks the old public URL stops serving. */
@EnabledIfEnvironmentVariable(named = "MEDIA_TEST_MINIO_URL", matches = "https?://.*")
class LegacyPostMediaMigrationMinioTest {

    @Test
    void oldPublicUrlStopsServingAndPrivateCopyIsNotAnonymouslyReadable() throws Exception {
        String endpoint = System.getenv("MEDIA_TEST_MINIO_URL").replaceAll("/$", "");
        var minio = MinioClient.builder().endpoint(endpoint)
                .credentials(System.getenv("MEDIA_TEST_MINIO_ACCESS_KEY"), System.getenv("MEDIA_TEST_MINIO_SECRET_KEY")).build();
        var storage = new MinioObjectStorageClient(minio);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String publicBucket = "legacy-public-" + suffix, privateBucket = "legacy-private-" + suffix;
        storage.initializePublicBucket(publicBucket);

        byte[] bytes = "legacy-post-image".getBytes();
        String legacyKey = "POST/alice/" + UUID.randomUUID() + "-holiday.png";
        String legacyUrl = endpoint + "/" + publicBucket + "/" + legacyKey;
        storage.putObject(publicBucket, legacyKey, new ByteArrayInputStream(bytes), bytes.length, "image/png");
        var http = HttpClient.newHttpClient();
        assertThat(anonymousGet(http, legacyUrl).statusCode()).isEqualTo(200);

        var file = MediaFile.builder().id(UUID.randomUUID().toString()).ownerId("alice").purpose(MediaPurpose.POST)
                .objectKey(legacyKey).url(legacyUrl).contentType("image/png").sizeBytes(bytes.length).build();
        var repository = mock(MediaFileRepository.class);
        when(repository.findLegacyPostMedia(privateBucket)).thenReturn(List.of(file));
        var references = mock(PostMediaReferenceClient.class);
        String protectedUrl = "/api/media/" + file.getId() + "/content/media.png";
        when(references.rewrite(legacyUrl, protectedUrl)).thenReturn(1);

        new LegacyPostMediaMigration(storage, repository, references, "APPLY", privateBucket, publicBucket).run(null);

        verify(references).rewrite(legacyUrl, protectedUrl);
        assertThat(file.getUrl()).isEqualTo(protectedUrl);
        // The URL that may still sit in caches, history or another session no longer returns the image.
        assertThat(anonymousGet(http, legacyUrl).statusCode()).isIn(403, 404);
        assertThat(anonymousGet(http, endpoint + "/" + privateBucket + "/" + file.getObjectKey()).statusCode()).isIn(401, 403);
        try (var in = storage.getObject(privateBucket, file.getObjectKey())) {
            assertThat(in.readAllBytes()).isEqualTo(bytes);
        }
        storage.removeObject(privateBucket, file.getObjectKey());
    }

    private static HttpResponse<byte[]> anonymousGet(HttpClient http, String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    }
}
