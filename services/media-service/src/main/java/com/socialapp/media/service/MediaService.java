package com.socialapp.media.service;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.media.dto.MediaFileResponse;
import com.socialapp.media.dto.UploadResponse;
import com.socialapp.media.entity.MediaFile;
import com.socialapp.media.entity.MediaPurpose;
import com.socialapp.media.privatecontent.ChatMediaAccessClient;
import com.socialapp.media.privatecontent.PostMediaAccessClient;
import com.socialapp.media.repository.MediaFileRepository;
import com.socialapp.media.storage.ObjectStorageClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
public class MediaService {

    // Content-type whitelist — the servlet-level max-file-size config only bounds
    // size, not type, so without this any file (executables, scripts, ...) could
    // be uploaded and served back from MinIO's public URL.
    private static final Set<String> IMAGE_CONTENT_TYPES = Set.of(
            "image/jpeg", "image/png", "image/gif", "image/webp");
    private static final Set<String> VIDEO_CONTENT_TYPES = Set.of(
            "video/mp4", "video/webm", "video/quicktime");
    // Voice messages (chat only) — browsers' MediaRecorder API produces
    // audio/webm almost universally; the rest are kept for headroom (e.g. a
    // future mobile client recording to a different container).
    private static final Set<String> AUDIO_CONTENT_TYPES = Set.of(
            "audio/webm", "audio/ogg", "audio/mpeg", "audio/mp4", "audio/wav", "audio/x-wav");
    // File attachments (chat only) — a fixed whitelist of common office/
    // document formats, same reasoning as the image/video whitelist above:
    // without one, chat could be used to upload and redistribute arbitrary
    // files (executables, scripts) from MinIO's public URL.
    private static final Set<String> DOCUMENT_CONTENT_TYPES = Set.of(
            "application/pdf",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/zip",
            "application/x-zip-compressed",
            "text/plain");
    private static final long IMAGE_MAX_BYTES = 10L * 1024 * 1024;
    // Profile/page art is always a still image and small — everything else
    // (post/chat) may legitimately be video, bounded only by the
    // existing servlet-level max-file-size (50MB).
    private static final Set<MediaPurpose> IMAGE_ONLY_PURPOSES =
            EnumSet.of(MediaPurpose.AVATAR, MediaPurpose.COVER, MediaPurpose.PAGE, MediaPurpose.GROUP);
    // Voice clips and file attachments only make sense as chat messages —
    // posts stay image-or-video, same as before this change.
    private static final Set<MediaPurpose> ATTACHMENT_PURPOSES = EnumSet.of(MediaPurpose.CHAT);
    // Stories, Reels and Groups were removed from the SE214 P0 scope. The enum
    // values stay so existing media rows still load; new uploads are refused.
    private static final Set<MediaPurpose> RETIRED_PURPOSES =
            EnumSet.of(MediaPurpose.STORY, MediaPurpose.REEL, MediaPurpose.GROUP);

    private final ObjectStorageClient objectStorageClient;
    private final MediaFileRepository mediaFileRepository;
    private final PostMediaAccessClient postAccess;
    private final ChatMediaAccessClient chatAccess;

    public MediaService(
            ObjectStorageClient objectStorageClient,
            MediaFileRepository mediaFileRepository,
            PostMediaAccessClient postAccess) {
        this(objectStorageClient, mediaFileRepository, postAccess, null);
    }

    @Autowired
    public MediaService(
            ObjectStorageClient objectStorageClient,
            MediaFileRepository mediaFileRepository,
            PostMediaAccessClient postAccess,
            ChatMediaAccessClient chatAccess) {
        this.objectStorageClient = objectStorageClient;
        this.mediaFileRepository = mediaFileRepository;
        this.postAccess = postAccess;
        this.chatAccess = chatAccess;
    }

    @Value("${media.private-bucket:}")
    private String privateBucket = "";

    @Value("${minio.public-endpoint}")
    private String publicEndpoint;

    @Value("${minio.bucket}")
    private String bucket;

    @Transactional
    public UploadResponse upload(String currentUserId, MultipartFile file, String purposeRaw) {
        if (currentUserId == null) {
            throw new UnauthorizedException("Not authenticated");
        }
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("File is required");
        }
        MediaPurpose purpose = parsePurpose(purposeRaw);
        validateFile(file, purpose);

        boolean protectedMedia = isPrivatePurpose(purpose);
        if (protectedMedia && (privateBucket.isBlank() || privateBucket.equals(bucket))) {
            throw new com.socialapp.common.exception.ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Private storage for " + purpose + " media is not configured");
        }
        String id = UUID.randomUUID().toString();
        String targetBucket = protectedMedia ? privateBucket : bucket;
        // Post and Chat media are stored in the private bucket with opaque keys that carry
        // neither the uploader's ID nor the original filename.
        String objectKey;
        if (purpose == MediaPurpose.POST) {
            objectKey = privateObjectKey(id);
        } else if (purpose == MediaPurpose.CHAT) {
            objectKey = privateChatObjectKey(id, file.getContentType());
        } else {
            objectKey = "%s/%s/%s-%s".formatted(purpose.name(), currentUserId, UUID.randomUUID(), sanitize(file.getOriginalFilename()));
        }

        try (InputStream inputStream = file.getInputStream()) {
            objectStorageClient.putObject(targetBucket, objectKey, inputStream, file.getSize(), file.getContentType());
        } catch (Exception e) {
            throw new BadRequestException("Failed to upload file");
        }

        String url = protectedMedia ? privateContentUrl(id, file.getContentType())
                : publicEndpoint + "/" + bucket + "/" + objectKey;

        MediaFile mediaFile = MediaFile.builder()
                .id(id)
                .storageBucket(protectedMedia ? targetBucket : null)
                .ownerId(currentUserId)
                .objectKey(objectKey)
                .url(url)
                .contentType(file.getContentType())
                .purpose(purpose)
                .sizeBytes(file.getSize())
                .createdAt(Instant.now())
                .build();
        mediaFile = mediaFileRepository.save(mediaFile);

        return new UploadResponse(mediaFile.getId(), mediaFile.getUrl());
    }

    @Transactional
    public void delete(String currentUserId, String id) {
        if (currentUserId == null) {
            throw new UnauthorizedException("Not authenticated");
        }
        MediaFile mediaFile = findOrThrow(id);
        if (!mediaFile.getOwnerId().equals(currentUserId)) {
            throw new ForbiddenException("Only the owner may delete this media file");
        }
        try {
            objectStorageClient.removeObject(mediaFile.getStorageBucket() != null ? mediaFile.getStorageBucket() : bucket, mediaFile.getObjectKey());
        } catch (Exception e) {
            throw new BadRequestException("Failed to delete file from storage");
        }
        mediaFileRepository.delete(mediaFile);
    }

    public MediaFileResponse get(String id) {
        MediaFile file = findOrThrow(id);
        String viewer = com.socialapp.common.security.CurrentUserContext.getUserId();
        // Existing internal Feign callers read metadata without a viewer on the loopback network.
        // The public gateway always authenticates /api/media and injects viewer identity.
        // This exception never returns bytes, object keys or a storage URL for private media.
        if (!isPrivatePurpose(file.getPurpose()) || viewer == null) return MediaFileResponse.from(file);
        authorize(file, viewer);
        // A reader of the Post/Chat learns who sent it from the Post/Chat itself, under its own
        // rules. Media metadata never adds the uploader's ID on top of that.
        return viewer.equals(file.getOwnerId()) ? MediaFileResponse.from(file) : MediaFileResponse.withoutOwner(file);
    }

    public record Content(InputStream stream, String contentType, long size) {}

    public Content content(String id, String viewerId) {
        MediaFile file = mediaFileRepository.findById(id).orElseThrow(MediaService::notFound);
        if (!isPrivatePurpose(file.getPurpose()) || privateBucket.isBlank() || !privateBucket.equals(file.getStorageBucket()))
            throw notFound();
        authorize(file, viewerId);
        try { return new Content(objectStorageClient.getObject(file.getStorageBucket(),file.getObjectKey()),file.getContentType(),file.getSizeBytes()); }
        catch (Exception ex) { throw new com.socialapp.common.exception.ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"Media is temporarily unavailable"); }
    }

    private static boolean isPrivatePurpose(MediaPurpose purpose) {
        return purpose == MediaPurpose.POST || purpose == MediaPurpose.CHAT;
    }

    /** Private object key of a Post media file; derived from the media ID only. */
    public static String privateObjectKey(String mediaId) {
        return MediaPurpose.POST.name() + "/" + mediaId;
    }

    /** Opaque private object key of a Chat media file; never carries uploader ID or original filename. */
    public static String privateChatObjectKey(String mediaId, String contentType) {
        return MediaPurpose.CHAT.name() + "/" + mediaId + extension(contentType);
    }

    /** Canonical API URL of a private media file; the file name is fixed by content type, never user input. */
    public static String privateContentUrl(String mediaId, String contentType) {
        return "/api/media/" + mediaId + "/content/media" + extension(contentType);
    }

    private static String extension(String contentType) {
        return switch (contentType == null ? "" : contentType) {
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "image/gif" -> ".gif";
            case "image/webp" -> ".webp";
            case "video/mp4" -> ".mp4";
            case "video/webm" -> ".webm";
            case "video/quicktime" -> ".mov";
            case "audio/webm" -> ".webm";
            case "audio/ogg" -> ".ogg";
            case "audio/mpeg" -> ".mp3";
            case "audio/mp4" -> ".m4a";
            case "audio/wav", "audio/x-wav" -> ".wav";
            case "application/pdf" -> ".pdf";
            case "application/msword" -> ".doc";
            case "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> ".docx";
            case "application/vnd.ms-excel" -> ".xls";
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> ".xlsx";
            case "application/vnd.ms-powerpoint" -> ".ppt";
            case "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> ".pptx";
            case "application/zip", "application/x-zip-compressed" -> ".zip";
            case "text/plain" -> ".txt";
            default -> "";
        };
    }

    // Missing, not private and not permitted all answer the same way, so a URL or ID taken
    // from another session cannot be used to learn whether the media exists.
    private static ResourceNotFoundException notFound() {
        return new ResourceNotFoundException("Media not found");
    }

    private void authorize(MediaFile file, String viewerId) {
        String effectiveViewer = viewerId == null ? "" : viewerId.trim();
        if (!effectiveViewer.isEmpty() && effectiveViewer.equals(file.getOwnerId())) return;
        if (file.getPurpose() == MediaPurpose.CHAT) {
            if (effectiveViewer.isEmpty() || chatAccess == null) {
                throw notFound();
            }
            boolean allowed;
            try {
                Map<String, Object> response = chatAccess.checkAccess(file.getId(), effectiveViewer);
                allowed = response != null && Boolean.TRUE.equals(response.get("allowed"));
            } catch (RuntimeException ex) {
                log.warn("Chat media access verification failed for mediaId={}; failing closed", file.getId(), ex);
                throw notFound();
            }
            if (allowed) return;
            throw notFound();
        }
        boolean allowed;
        try {
            allowed = postAccess.canRead(file.getUrl(), file.getOwnerId(), effectiveViewer);
        } catch (RuntimeException ex) {
            throw new com.socialapp.common.exception.ApiException(
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "Media access could not be verified");
        }
        if (allowed) return;
        if (!effectiveViewer.isEmpty() && com.socialapp.common.security.CurrentUserContext.hasAdminRole()) {
            boolean proposalImage;
            try {
                proposalImage = postAccess.isProposalImage(file.getId());
            } catch (RuntimeException ex) {
                throw new com.socialapp.common.exception.ApiException(
                        org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                        "Media access could not be verified");
            }
            if (proposalImage) return;
        }
        throw notFound();
    }

    private MediaFile findOrThrow(String id) {
        return mediaFileRepository.findById(id).orElseThrow(MediaService::notFound);
    }

    private MediaPurpose parsePurpose(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BadRequestException("purpose is required");
        }
        MediaPurpose purpose;
        try {
            purpose = MediaPurpose.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid purpose: " + raw);
        }
        if (RETIRED_PURPOSES.contains(purpose)) {
            throw new BadRequestException("Purpose is no longer supported: " + purpose);
        }
        return purpose;
    }

    private void validateFile(MultipartFile file, MediaPurpose purpose) {
        String contentType = file.getContentType();
        boolean isImage = contentType != null && IMAGE_CONTENT_TYPES.contains(contentType);
        boolean isVideo = contentType != null && VIDEO_CONTENT_TYPES.contains(contentType);
        boolean isAttachment = ATTACHMENT_PURPOSES.contains(purpose) && contentType != null
                && (AUDIO_CONTENT_TYPES.contains(contentType) || DOCUMENT_CONTENT_TYPES.contains(contentType));
        if (!isImage && !isVideo && !isAttachment) {
            throw new BadRequestException("Unsupported file type: " + contentType);
        }
        if (IMAGE_ONLY_PURPOSES.contains(purpose)) {
            if (isVideo) {
                throw new BadRequestException(purpose + " must be an image, not a video");
            }
            if (file.getSize() > IMAGE_MAX_BYTES) {
                throw new BadRequestException(purpose + " image must be 10MB or smaller");
            }
        }
        if (isImage) {
            validateImageMagicBytes(file, contentType);
        }
    }

    private void validateImageMagicBytes(MultipartFile file, String contentType) {
        byte[] header = new byte[12];
        int readTotal = 0;
        try (InputStream in = file.getInputStream()) {
            while (readTotal < header.length) {
                int read = in.read(header, readTotal, header.length - readTotal);
                if (read < 0) {
                    break;
                }
                readTotal += read;
            }
        } catch (IOException ex) {
            throw new BadRequestException("Could not inspect uploaded image content");
        }
        if (!matchesImageMagicBytes(header, readTotal, contentType)) {
            throw new BadRequestException("File content does not match declared image type: " + contentType);
        }
    }

    private static boolean matchesImageMagicBytes(byte[] bytes, int length, String contentType) {
        return switch (contentType) {
            case "image/png" -> length >= 8
                    && (bytes[0] & 0xFF) == 0x89
                    && bytes[1] == 0x50
                    && bytes[2] == 0x4E
                    && bytes[3] == 0x47
                    && bytes[4] == 0x0D
                    && bytes[5] == 0x0A
                    && bytes[6] == 0x1A
                    && bytes[7] == 0x0A;
            case "image/jpeg" -> length >= 3
                    && (bytes[0] & 0xFF) == 0xFF
                    && (bytes[1] & 0xFF) == 0xD8
                    && (bytes[2] & 0xFF) == 0xFF;
            case "image/gif" -> length >= 6
                    && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == '8'
                    && (bytes[4] == '7' || bytes[4] == '9') && bytes[5] == 'a';
            case "image/webp" -> length >= 12
                    && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                    && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
            default -> false;
        };
    }

    private String sanitize(String filename) {
        if (filename == null || filename.isBlank()) {
            return "file";
        }
        String safe = filename.replaceAll("[^a-zA-Z0-9._-]", "_");
        return safe.isBlank() || safe.startsWith(".") ? "file" + safe : safe;
    }
}
