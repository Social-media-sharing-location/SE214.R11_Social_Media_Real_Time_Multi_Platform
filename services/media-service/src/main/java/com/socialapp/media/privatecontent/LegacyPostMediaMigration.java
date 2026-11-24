package com.socialapp.media.privatecontent;

import com.socialapp.media.entity.MediaFile;
import com.socialapp.media.repository.MediaFileRepository;
import com.socialapp.media.service.MediaService;
import com.socialapp.media.storage.ObjectStorageClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;

/**
 * Moves Post media that was uploaded before private storage into the private bucket, so
 * its old public object URL stops working and every read goes through the Post's rules.
 *
 * <p>Off by default. {@code media.legacy-migration.mode=DRY_RUN} only lists what would
 * move; {@code APPLY} moves it. Runs before {@link PrivateBucketInitializer}, which still
 * refuses to start while any Post media remains outside the private bucket.
 *
 * <p>Per file: copy to the private bucket and compare SHA-256, point Posts at the API URL,
 * delete the public copy, then update the media row. Keys and URLs depend only on the media
 * ID, so a run that stops half way can be repeated.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LegacyPostMediaMigration implements ApplicationRunner {

    enum Mode { OFF, DRY_RUN, APPLY }

    private static final Logger log = LoggerFactory.getLogger(LegacyPostMediaMigration.class);

    private final ObjectStorageClient storage;
    private final MediaFileRepository repository;
    private final PostMediaReferenceClient references;
    private final Mode mode;
    private final String privateBucket;
    private final String publicBucket;

    public LegacyPostMediaMigration(ObjectStorageClient storage, MediaFileRepository repository,
                                    PostMediaReferenceClient references,
                                    @Value("${media.legacy-migration.mode:OFF}") String mode,
                                    @Value("${media.private-bucket:}") String privateBucket,
                                    @Value("${minio.bucket}") String publicBucket) {
        this.storage = storage;
        this.repository = repository;
        this.references = references;
        this.mode = parse(mode);
        this.privateBucket = privateBucket;
        this.publicBucket = publicBucket;
    }

    @Override
    public void run(ApplicationArguments arguments) throws Exception {
        if (mode == Mode.OFF) return;
        if (privateBucket.isBlank() || privateBucket.equals(publicBucket)) {
            throw new IllegalStateException("Legacy Post media migration requires a separate private bucket");
        }
        List<MediaFile> legacy = repository.findLegacyPostMedia(privateBucket);
        log.info("Legacy Post media migration ({}): {} file(s) outside the private bucket", mode, legacy.size());
        if (mode == Mode.DRY_RUN) {
            // IDs and sizes only: URLs and object keys of legacy files contain user IDs.
            legacy.forEach(file -> log.info("Would move media {} ({} bytes)", file.getId(), file.getSizeBytes()));
            return;
        }
        storage.initializePrivateBucket(privateBucket);
        int failed = 0;
        for (MediaFile file : legacy) {
            try {
                int posts = migrate(file);
                log.info("Moved media {} to private storage; {} Post reference(s) updated", file.getId(), posts);
            } catch (Exception failure) {
                failed++;
                log.warn("Could not move media {}: {}", file.getId(), failure.getMessage());
            }
        }
        if (failed > 0) {
            throw new IllegalStateException(failed + " legacy Post media file(s) could not be moved; rerun after fixing the cause");
        }
    }

    int migrate(MediaFile file) throws Exception {
        String sourceBucket = file.getStorageBucket() != null ? file.getStorageBucket() : publicBucket;
        String targetKey = MediaService.privateObjectKey(file.getId());
        String targetUrl = MediaService.privateContentUrl(file.getId(), file.getContentType());

        byte[] bytes = readSource(file, sourceBucket, targetKey);
        if (bytes.length != file.getSizeBytes()) {
            throw new IllegalStateException("Stored size does not match the recorded size");
        }
        storage.putObject(privateBucket, targetKey, new ByteArrayInputStream(bytes), bytes.length, file.getContentType());
        byte[] copy = read(privateBucket, targetKey);
        if (!MessageDigest.isEqual(sha256(bytes), sha256(copy))) {
            storage.removeObject(privateBucket, targetKey);
            throw new IllegalStateException("Private copy does not match the original");
        }

        int posts = references.rewrite(file.getUrl(), targetUrl);
        if (!sourceBucket.equals(privateBucket) || !file.getObjectKey().equals(targetKey)) {
            storage.removeObject(sourceBucket, file.getObjectKey());
        }
        file.setUrl(targetUrl);
        file.setStorageBucket(privateBucket);
        file.setObjectKey(targetKey);
        repository.save(file);
        return posts;
    }

    /**
     * Reads the legacy object. If an earlier run already deleted it after copying, the
     * private copy is used instead, provided it has the recorded size.
     */
    private byte[] readSource(MediaFile file, String sourceBucket, String targetKey) throws Exception {
        try {
            return read(sourceBucket, file.getObjectKey());
        } catch (Exception missing) {
            byte[] copy;
            try {
                copy = read(privateBucket, targetKey);
            } catch (Exception noCopy) {
                throw new IllegalStateException("Original object is unavailable and no private copy exists", missing);
            }
            if (copy.length != file.getSizeBytes()) throw new IllegalStateException("Original object is unavailable", missing);
            return copy;
        }
    }

    private byte[] read(String bucket, String key) throws Exception {
        try (InputStream in = storage.getObject(bucket, key)) {
            return in.readAllBytes();
        }
    }

    private static byte[] sha256(byte[] bytes) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(bytes);
    }

    private static Mode parse(String raw) {
        try {
            return Mode.valueOf((raw == null || raw.isBlank() ? "OFF" : raw.trim()).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException("media.legacy-migration.mode must be OFF, DRY_RUN or APPLY");
        }
    }
}
