package com.socialapp.post.repository;

import com.socialapp.common.enums.Privacy;
import com.socialapp.post.entity.Post;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface PostRepository extends JpaRepository<Post, String> {

    @org.springframework.data.jpa.repository.Query("select distinct p from Post p join p.mediaUrls url where url=:url and p.authorId=:ownerId")
    List<Post> findOwnedMediaPosts(@org.springframework.data.repository.query.Param("url") String url,
            @org.springframework.data.repository.query.Param("ownerId") String ownerId);

    @Query(value = "select exists(select 1 from {h-schema}places p where p.cover_image_url = :url "
            + "and (p.record_status = 'ACTIVE' or p.merged_into_place_id is not null or p.relocated_to_place_id is not null))",
            nativeQuery = true)
    boolean existsVisiblePlaceCoverImage(@Param("url") String url);

    @Query(value = "select exists(select 1 from {h-schema}proposal_images pi where pi.media_id = :mediaId)",
            nativeQuery = true)
    boolean existsProposalImage(@Param("mediaId") String mediaId);

    @Query(value = "select exists(select 1 from {h-schema}posts where id = :id and post_type is not null)", nativeQuery = true)
    boolean isPlaceLinked(@Param("id") String id);

    @Query(value = "select exists(select 1 from {h-schema}posts where id = :id and post_type is not null and publish_status <> 'PUBLISHED')", nativeQuery = true)
    boolean isUnpublished(@Param("id") String id);

    @Query(value = "with recursive chain(id, place_id, shared_post_id, depth, visited) as ("
            + "select p.id, p.place_id, p.shared_post_id, 0, array[cast(p.id as text)] "
            + "from {h-schema}posts p where p.id = :id "
            + "union all "
            + "select parent.id, parent.place_id, parent.shared_post_id, c.depth + 1, c.visited || cast(parent.id as text) "
            + "from chain c join {h-schema}posts parent on parent.id = c.shared_post_id "
            + "where c.shared_post_id is not null and c.depth < 32 and not (cast(parent.id as text) = any(c.visited))"
            + ") "
            + "select exists(select 1 from chain c join {h-schema}places l on l.id = c.place_id "
            + "where l.business_status in ('PERMANENTLY_CLOSED','RELOCATED') or l.record_status <> 'ACTIVE')",
            nativeQuery = true)
    boolean isInteractionClosed(@Param("id") String id);

    // Sort is supplied by the caller (pinned-first for author feeds) rather than
    // baked into the method name via OrderBy.
    @Query("select p from Post p where p.authorId = :authorId and (p.publishStatus is null or p.publishStatus = 'PUBLISHED')")
    Page<Post> findByAuthorId(@Param("authorId") String authorId, Pageable pageable);

    // Privacy is narrowed in SQL so posts the viewer can never read do not use up the page.
    @Query("select p from Post p where p.authorId = :authorId and p.privacy in :privacies "
            + "and (p.publishStatus is null or p.publishStatus = 'PUBLISHED')")
    org.springframework.data.domain.Slice<Post> findByAuthorIdAndPrivacyIn(@Param("authorId") String authorId,
            @Param("privacies") java.util.Collection<com.socialapp.common.enums.Privacy> privacies, Pageable pageable);

    @Query("select p from Post p where p.pageId = :pageId and (p.publishStatus is null or p.publishStatus = 'PUBLISHED') order by p.createdAt desc")
    Page<Post> findByPageIdOrderByCreatedAtDesc(@Param("pageId") String pageId, Pageable pageable);

    List<Post> findByIdIn(List<String> ids);

    // BR-09: only PUBLIC reviews may reach the feed of someone who is not the author's friend.
    @Query(value = "select p.id from {h-schema}posts p join {h-schema}places l on l.id = p.place_id "
            + "where p.post_type = 'REVIEW' and p.publish_status = 'PUBLISHED' and p.privacy = 'PUBLIC' "
            + "and p.author_id <> :viewerId and l.record_status = 'ACTIVE' "
            + "and l.business_status not in ('PERMANENTLY_CLOSED','RELOCATED') "
            + "order by p.published_at desc, p.id desc limit :limit", nativeQuery = true)
    List<String> findRecentPublicReviewIds(@Param("viewerId") String viewerId, @Param("limit") int limit);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query(value = "update {h-schema}post_media_urls set media_url = :to where media_url = :from", nativeQuery = true)
    int rewriteMediaUrl(@Param("from") String from, @Param("to") String to);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    // No clamp here: a clamp makes the result depend on delivery order (-1 then +1 from 0
    // would end at 1). A plain sum always ends at the number of stored reactions.
    @Query(value = "update {h-schema}posts set reaction_count = reaction_count + :delta where id = :id", nativeQuery = true)
    int addReactionDelta(@Param("id") String id, @Param("delta") int delta);

    // Global search only ever searches PUBLIC posts — see PostService.searchPublicPosts.
    @Query("select p from Post p where lower(p.content) like lower(concat('%', :content, '%')) and p.privacy = :privacy "
            + "and (p.publishStatus is null or p.publishStatus = 'PUBLISHED')")
    Page<Post> findByContentContainingIgnoreCaseAndPrivacy(@Param("content") String content, @Param("privacy") Privacy privacy, Pageable pageable);
}
