package com.socialapp.media.repository;

import com.socialapp.media.entity.MediaFile;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MediaFileRepository extends JpaRepository<MediaFile, String> {
    long countByPurposeAndStorageBucketIsNull(com.socialapp.media.entity.MediaPurpose purpose);
    long countByPurposeAndStorageBucketNot(com.socialapp.media.entity.MediaPurpose purpose, String bucket);

    /** Post media stored anywhere but the private bucket, oldest first. */
    @org.springframework.data.jpa.repository.Query("select m from MediaFile m where m.purpose = com.socialapp.media.entity.MediaPurpose.POST "
            + "and (m.storageBucket is null or m.storageBucket <> :privateBucket) order by m.createdAt, m.id")
    java.util.List<MediaFile> findLegacyPostMedia(@org.springframework.data.repository.query.Param("privateBucket") String privateBucket);
}
