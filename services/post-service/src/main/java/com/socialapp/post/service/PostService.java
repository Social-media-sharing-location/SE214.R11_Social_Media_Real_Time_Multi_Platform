package com.socialapp.post.service;

import com.socialapp.common.enums.Privacy;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.event.PostCreatedEvent;
import com.socialapp.common.event.PostTaggedEvent;
import com.socialapp.common.exception.ApiException;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.exception.ServiceUnavailableException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.moderation.ProfanityFilter;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostAuthorDisplayNameClient;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.dto.CreatePostRequest;
import com.socialapp.post.dto.FanpageReviewReplyResponse;
import com.socialapp.post.dto.PostView;
import com.socialapp.post.dto.ShareRequest;
import com.socialapp.post.dto.UpdatePostRequest;
import com.socialapp.post.entity.Post;
import com.socialapp.post.repository.PostRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

@Slf4j
@Service
@RequiredArgsConstructor
public class PostService {

    private final PostRepository postRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final UserServiceClient userServiceClient;
    private final FanpageAuthorizationClient fanpageAuthorizationClient;

    @org.springframework.beans.factory.annotation.Autowired
    private com.socialapp.post.client.PostRelationshipClient typedRelationships;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.socialapp.post.repository.PlaceLinkedPostRepository placeLinkedPosts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PostAuthorDisplayNameClient authorDisplayNames;

    public Post createPost(CreatePostRequest request) {
        String authorId = CurrentUserContext.getUserId();
        if (authorId == null || authorId.isBlank()) {
            throw new UnauthorizedException("Authentication required");
        }
        // Groups are outside the SE214 P0 scope (group-service was removed);
        // new group-targeted posts are rejected instead of silently going public.
        if (request.groupId() != null) {
            throw new BadRequestException("Group posts are no longer supported");
        }
        if (request.pageId() != null && request.pageId().isBlank()) {
            throw new BadRequestException("Container id cannot be blank");
        }
        boolean hasContent = request.content() != null && !request.content().isBlank();
        boolean hasMedia = request.mediaUrls() != null && !request.mediaUrls().isEmpty();
        if (!hasContent && !hasMedia) {
            throw new BadRequestException("A post requires at least content or media");
        }
        rejectIfProfane(request.content());

        Privacy privacy = request.privacy() != null ? request.privacy() : Privacy.PUBLIC;
        validatePrivacyAudience(privacy, request.customAudienceUserIds());

        authorizeContainerPost(request, authorId);
        Post post = Post.builder()
                .authorId(authorId)
                .content(request.content())
                .mediaUrls(request.mediaUrls() != null ? request.mediaUrls() : Collections.emptyList())
                .privacy(privacy)
                .customAudienceUserIds(request.customAudienceUserIds() != null ? request.customAudienceUserIds() : Collections.emptyList())
                .taggedUserIds(request.taggedUserIds() != null ? request.taggedUserIds() : Collections.emptyList())
                .pageId(request.pageId())
                .build();

        Post saved = postRepository.save(post);

        PostCreatedEvent event = new PostCreatedEvent(
                saved.getId(), saved.getAuthorId(), saved.getGroupId(), saved.getPageId(),
                saved.getPrivacy().name(), Instant.now());
        kafkaTemplate.send(KafkaTopics.POST_CREATED, saved.getId(), event);

        if (request.taggedUserIds() != null) {
            request.taggedUserIds().forEach(taggedUserId -> publishTagged(saved.getId(), authorId, taggedUserId));
        }

        return saved;
    }

    private void authorizeContainerPost(CreatePostRequest request, String authorId) {
        if (request.pageId() != null && !request.pageId().isBlank()) {
            authorizePagePostManagement(request.pageId(), authorId, "Only a current page manager may create a page post");
        }
    }

    private void authorizePagePostManagement(String pageId, String userId, String forbiddenMessage) {
        if (!canManagePagePosts(pageId, userId)) {
            throw new ForbiddenException("PERMISSION_DENIED", forbiddenMessage);
        }
    }

    private boolean canManagePagePosts(String pageId, String userId) {
        try {
            return fanpageAuthorizationClient.canManagePosts(pageId, userId);
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("fanpage-service authorization check unavailable: {}", ex.toString());
            throw new ServiceUnavailableException("Cannot verify page permissions right now; please retry");
        }
    }

    /**
     * Raw, unenforced fetch — used internally (update/delete/pin ownership checks,
     * sharePost's source lookup) and by the {@code GET /api/posts/{id}} endpoint,
     * which is also called service-to-service via Feign (e.g. comment-service
     * resolving a post's owner). Those internal calls carry no viewer identity
     * (X-User-Id is only set by api-gateway, not propagated across Feign calls),
     * so enforcing privacy here would incorrectly block them. Visibility is
     * instead enforced on the human-browsing list endpoints below
     * (getPostsByAuthor/ByPage) and in sharePost, which are never
     * Feign-called by another service.
     */
    public Post getPost(String id) {
        return postRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Post not found: " + id));
    }

    /** Public single-item reads hide inaccessible posts as not found. */
    public Post getVisiblePost(String id, String viewerId) {
        Post post = getPost(id);
        if (!canView(post, blankToNull(viewerId))) {
            throw new ResourceNotFoundException("Post not found");
        }
        return post;
    }

    /** Public batch reads return only items the current viewer may read. */
    public List<Post> getVisiblePostsByIds(List<String> ids, String viewerId) {
        String viewer = blankToNull(viewerId);
        var lookup = memoizedRelationshipLookup(viewer);
        return postRepository.findByIdIn(ids).stream()
                .filter(post -> canView(post, viewer, lookup))
                .toList();
    }

    /** Public/internal batch reads enriched with typed place-linked projection fields (#234 / C-01). */
    public List<PostView> getVisiblePostViewsByIds(List<String> ids, String viewerId) {
        List<Post> visible = getVisiblePostsByIds(ids, viewerId);
        return projectPosts(visible, viewerId);
    }

    /** Author timeline reads enriched with typed place-linked projection fields (#234 / C-01). */
    public Page<PostView> getPostViewsByAuthor(String authorId, Pageable pageable) {
        Page<Post> visible = getPostsByAuthor(authorId, pageable);
        return new PageImpl<>(projectPosts(visible.getContent(), CurrentUserContext.getUserId()),
                visible.getPageable(), visible.getTotalElements());
    }

    /** Fanpage timeline reads enriched with typed place-linked projection fields. */
    public Page<PostView> getPostViewsByPage(String pageId, Pageable pageable) {
        Page<Post> visible = getPostsByPage(pageId, pageable);
        return new PageImpl<>(projectPosts(visible.getContent(), CurrentUserContext.getUserId()),
                visible.getPageable(), visible.getTotalElements());
    }

    /** Public search reads enriched with typed place-linked projection fields. */
    public Page<PostView> searchPublicPostViews(String query, Pageable pageable) {
        Page<Post> visible = searchPublicPosts(query, pageable);
        return new PageImpl<>(projectPosts(visible.getContent(), CurrentUserContext.getUserId()),
                visible.getPageable(), visible.getTotalElements());
    }

    /**
     * Projects visible posts into {@link PostView}: pure legacy posts retain all legacy fields unchanged;
     * place-linked typed posts ({@code SHARE}, {@code REVIEW}, {@code PROMOTION}) are batch-enriched with
     * typed metadata, review score/attributes, Official Fanpage replies, permissions, and author displayName.
     */
    public List<PostView> projectPosts(List<Post> posts, String viewerId) {
        if (posts == null || posts.isEmpty()) {
            return List.of();
        }
        if (placeLinkedPosts == null) {
            return posts.stream().map(PostView::fromLegacy).toList();
        }
        List<String> postIds = posts.stream().map(Post::getId).filter(Objects::nonNull).toList();
        Map<String, Map<String, Object>> typedById = placeLinkedPosts.findTypedMetadataByIds(postIds);
        if (typedById == null || typedById.isEmpty()) {
            return posts.stream().map(PostView::fromLegacy).toList();
        }

        String viewer = blankToNull(viewerId);
        List<String> reviewIds = new ArrayList<>();
        Set<String> placeIds = new LinkedHashSet<>();
        Set<String> typedAuthorIds = new LinkedHashSet<>();

        for (Post post : posts) {
            Map<String, Object> row = typedById.get(post.getId());
            if (row == null) {
                continue;
            }
            if ("REVIEW".equals(row.get("post_type"))) {
                reviewIds.add(post.getId());
            }
            Object placeIdObj = row.get("place_id");
            if (placeIdObj instanceof String placeId && !placeId.isBlank()) {
                placeIds.add(placeId);
            }
            if (post.getAuthorId() != null && !post.getAuthorId().isBlank()) {
                typedAuthorIds.add(post.getAuthorId());
            }
        }

        Map<String, List<PostView.ReviewAttributeView>> attributesByReview = reviewIds.isEmpty()
                ? Map.of()
                : placeLinkedPosts.attributesByReviewIds(reviewIds);
        Map<String, List<FanpageReviewReplyResponse>> repliesByReview = reviewIds.isEmpty()
                ? Map.of()
                : placeLinkedPosts.fanpageRepliesByReviewIds(reviewIds);
        Set<String> interactivePlaces = (viewer == null || placeIds.isEmpty())
                ? Set.of()
                : placeLinkedPosts.interactivePlaceIds(placeIds);
        Map<String, String> displayNames = resolveAuthorDisplayNames(typedAuthorIds);

        List<PostView> views = new ArrayList<>(posts.size());
        for (Post post : posts) {
            Map<String, Object> row = typedById.get(post.getId());
            if (row == null) {
                views.add(PostView.fromLegacy(post));
                continue;
            }
            String postType = (String) row.get("post_type");
            String placeId = (String) row.get("place_id");
            String placeProposalId = (String) row.get("place_proposal_id");
            String publishStatus = (String) row.get("publish_status");
            Instant publishedAt = toInstant(row.get("published_at"));
            Long version = row.get("effective_version") instanceof Number n ? n.longValue() : null;
            Integer editCount = row.get("effective_edits") instanceof Number n ? n.intValue() : null;
            boolean isReview = "REVIEW".equals(postType);
            boolean owner = viewer != null && viewer.equals(post.getAuthorId());
            boolean interactive = viewer != null && placeId != null
                    && interactivePlaces != null && interactivePlaces.contains(placeId);
            PostView.PermissionsView permissions = new PostView.PermissionsView(
                    true, interactive, interactive, interactive && !owner && isReview, false);
            PostView.ReviewView review = null;
            List<FanpageReviewReplyResponse> fanpageReplies = null;
            if (isReview) {
                Integer authorScore = row.get("author_score") instanceof Number n ? n.intValue() : null;
                List<PostView.ReviewAttributeView> attrs = attributesByReview == null
                        ? List.of()
                        : attributesByReview.getOrDefault(post.getId(), List.of());
                review = new PostView.ReviewView(authorScore, attrs);
                fanpageReplies = repliesByReview == null
                        ? List.of()
                        : repliesByReview.getOrDefault(post.getId(), List.of());
            }
            views.add(PostView.fromTyped(
                    post,
                    postType,
                    placeId,
                    placeProposalId,
                    publishStatus,
                    publishedAt,
                    version,
                    editCount,
                    displayNames.get(post.getAuthorId()),
                    permissions,
                    review,
                    fanpageReplies
            ));
        }
        return views;
    }

    private Map<String, String> resolveAuthorDisplayNames(Collection<String> authorIds) {
        if (authorDisplayNames == null || authorIds == null || authorIds.isEmpty()) {
            return Map.of();
        }
        List<String> distinct = authorIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        try {
            Map<String, String> fetched = authorDisplayNames.getDisplayNames(String.join(",", distinct));
            if (fetched == null || fetched.isEmpty()) {
                return Map.of();
            }
            Map<String, String> clean = new LinkedHashMap<>();
            for (var entry : fetched.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isBlank()) {
                    clean.put(entry.getKey(), entry.getValue().trim());
                }
            }
            return clean;
        } catch (RuntimeException ex) {
            log.debug("author display-name lookup unavailable: {}", ex.toString());
            return Map.of();
        }
    }

    private static Instant toInstant(Object value) {
        if (value instanceof Timestamp ts) {
            return ts.toInstant();
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof OffsetDateTime odt) {
            return odt.toInstant();
        }
        return null;
    }

    /**
     * Private Feign endpoint for new interactions (comment create/edit, reactions).
     * Returns exists=false when the viewer cannot read the post (including bidirectional block on any post),
     * and returns denialCode=PLACE_CLOSED when the linked Place (or repost ancestor) is closed.
     */
    public ContentAccessResponse commentAccess(String id, String viewerId) {
        String viewer = blankToNull(viewerId);
        return postRepository.findById(id)
                .map(post -> {
                    if (!canView(post, viewer)) {
                        return new ContentAccessResponse(false, false, null);
                    }
                    if (postRepository.isInteractionClosed(id)) {
                        return new ContentAccessResponse(true, false, post.getAuthorId(),
                                ContentAccessResponse.DENIAL_PLACE_CLOSED);
                    }
                    return new ContentAccessResponse(true, true, post.getAuthorId());
                })
                .orElseGet(() -> new ContentAccessResponse(false, false, null));
    }

    /**
     * Private Feign endpoint for reading comment history. A closed Place keeps its
     * history readable for viewers who may still see the post. No owner ID is returned
     * because readers never need it.
     */
    public ContentAccessResponse commentReadAccess(String id, String viewerId) {
        return postRepository.findById(id)
                .map(post -> new ContentAccessResponse(true, canView(post, blankToNull(viewerId)), null))
                .orElseGet(() -> new ContentAccessResponse(false, false, null));
    }

    private com.socialapp.post.client.PostRelationshipClient.Relationship lookupRelationship(
            String authorId, String viewerId) {
        if (typedRelationships == null) {
            log.warn("PostRelationshipClient not configured; failing closed for relationship check");
            return null;
        }
        try {
            return typedRelationships.get(authorId, viewerId);
        } catch (ApiException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("user-service relationship check unavailable: {}", ex.toString());
            throw new ServiceUnavailableException("Cannot verify relationship right now; please retry");
        }
    }

    private Function<String, com.socialapp.post.client.PostRelationshipClient.Relationship> memoizedRelationshipLookup(
            String viewerId) {
        if (viewerId == null) {
            return authorId -> null;
        }
        Map<String, Optional<com.socialapp.post.client.PostRelationshipClient.Relationship>> cache = new HashMap<>();
        return authorId -> cache.computeIfAbsent(authorId,
                id -> Optional.ofNullable(lookupRelationship(id, viewerId))).orElse(null);
    }

    public boolean canReadMedia(String mediaUrl, String ownerId, String viewerId) {
        if (mediaUrl == null || mediaUrl.isBlank()) return false;
        if (postRepository.existsVisiblePlaceCoverImage(mediaUrl)) return true;
        String viewer = blankToNull(viewerId);
        if (ownerId == null || viewer == null) return false;
        var lookup = memoizedRelationshipLookup(viewer);
        return postRepository.findOwnedMediaPosts(mediaUrl, ownerId).stream()
                .anyMatch(post -> canView(post, viewer, lookup));
    }

    public boolean isProposalImage(String mediaId) {
        return mediaId != null && !mediaId.isBlank() && postRepository.existsProposalImage(mediaId.trim());
    }

    private static final java.util.regex.Pattern PROTECTED_MEDIA_URL =
            java.util.regex.Pattern.compile("/api/media/[A-Za-z0-9-]+/content/media(\\.[a-z0-9]+)?");

    /**
     * Replaces a legacy public media URL with its protected API URL in every Post that holds
     * it. Only legacy absolute URLs may be replaced, and only by a protected API URL, so this
     * cannot be used to attach someone's media to other Posts or to make media public again.
     */
    public int rewriteMediaReference(String from, String to) {
        if (from == null || !(from.startsWith("http://") || from.startsWith("https://"))
                || to == null || !PROTECTED_MEDIA_URL.matcher(to).matches()) {
            throw new BadRequestException("Invalid media reference rewrite");
        }
        return postRepository.rewriteMediaUrl(from, to);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public Post updatePost(String id, UpdatePostRequest request) {
        Post post = getPost(id);
        String currentUserId = blankToNull(CurrentUserContext.getUserId());
        if (currentUserId == null) {
            throw new UnauthorizedException("Authentication required");
        }
        if (post.getPageId() != null && !post.getPageId().isBlank()) {
            if (!canManagePagePosts(post.getPageId(), currentUserId)) {
                if (!canView(post, currentUserId)) {
                    throw new ResourceNotFoundException("Post not found");
                }
                throw new ForbiddenException("PERMISSION_DENIED", "Only a current page manager may update this page post");
            }
        } else if (!post.getAuthorId().equals(currentUserId)) {
            if (!canView(post, currentUserId)) {
                throw new ResourceNotFoundException("Post not found");
            }
            throw new ForbiddenException("PERMISSION_DENIED", "Only the author can update this post");
        }
        if (postRepository.isPlaceLinked(id)) {
            throw new PostPayloadFailure(409, "USE_TYPED_PATCH", "Place-linked Posts must be updated through their typed PATCH endpoint");
        }
        if (request.content() != null) {
            rejectIfProfane(request.content());
            post.setContent(request.content());
        }
        if (request.mediaUrls() != null) {
            post.setMediaUrls(request.mediaUrls());
        }
        if (request.privacy() != null) {
            post.setPrivacy(request.privacy());
        }
        if (request.customAudienceUserIds() != null) {
            post.setCustomAudienceUserIds(request.customAudienceUserIds());
        }
        validatePrivacyAudience(post.getPrivacy(), post.getCustomAudienceUserIds());

        Set<String> newlyTagged = Collections.emptySet();
        if (request.taggedUserIds() != null) {
            newlyTagged = new HashSet<>(request.taggedUserIds());
            newlyTagged.removeAll(post.getTaggedUserIds());
            post.setTaggedUserIds(request.taggedUserIds());
        }

        post.setUpdatedAt(Instant.now());
        Post saved = postRepository.save(post);

        newlyTagged.forEach(taggedUserId -> publishTagged(saved.getId(), saved.getAuthorId(), taggedUserId));

        return saved;
    }

    @org.springframework.transaction.annotation.Transactional
    public void deletePost(String id) {
        Post post = getPost(id);
        String currentUserId = blankToNull(CurrentUserContext.getUserId());
        if (currentUserId == null) {
            throw new UnauthorizedException("Authentication required");
        }
        if (post.getPageId() != null && !post.getPageId().isBlank()) {
            authorizePagePostManagement(post.getPageId(), currentUserId,
                    "Only a current page manager may delete this page post");
        } else if (!post.getAuthorId().equals(currentUserId)) {
            throw new ForbiddenException("PERMISSION_DENIED", "Only the author can delete this post");
        }
        java.util.Optional<String> reviewPlaceId = placeLinkedPosts == null
                ? java.util.Optional.empty()
                : placeLinkedPosts.reviewPlaceId(id);
        postRepository.delete(post);
        if (reviewPlaceId.isPresent()) {
            postRepository.flush();
            placeLinkedPosts.recalculateAttributeSummary(reviewPlaceId.get());
        }
    }

    public Page<Post> getPostsByAuthor(String authorId, Pageable pageable) {
        return filterVisible(postRepository.findByAuthorId(authorId, pageable), CurrentUserContext.getUserId());
    }

    public Post pinPost(String id) {
        return setPinned(id, true);
    }

    public Post unpinPost(String id) {
        return setPinned(id, false);
    }

    private Post setPinned(String id, boolean pinned) {
        Post post = getPost(id);
        String currentUserId = blankToNull(CurrentUserContext.getUserId());
        if (currentUserId == null) {
            throw new UnauthorizedException("Authentication required");
        }
        if (post.getPageId() != null && !post.getPageId().isBlank()) {
            authorizePagePostManagement(post.getPageId(), currentUserId,
                    "Only a current page manager may pin this page post");
        } else if (!post.getAuthorId().equals(currentUserId)) {
            throw new ForbiddenException("Only the author can pin this post");
        }
        if (postRepository.isPlaceLinked(id)) throw new PostPayloadFailure(409, "USE_TYPED_PATCH", "Pinning is only supported for legacy Posts");
        post.setPinned(pinned);
        post.setUpdatedAt(Instant.now());
        return postRepository.save(post);
    }

    public Page<Post> getPostsByPage(String pageId, Pageable pageable) {
        return filterVisible(postRepository.findByPageIdOrderByCreatedAtDesc(pageId, pageable), CurrentUserContext.getUserId());
    }

    public List<Post> getPostsByIds(List<String> ids) {
        return postRepository.findByIdIn(ids).stream().filter(post -> !postRepository.isUnpublished(post.getId())).toList();
    }

    /**
     * Global content search — deliberately PUBLIC-only. Passes the authenticated viewer into
     * {@code filterVisible} so bidirectional blocks hide blocked/blocking authors' posts (#226).
     */
    public Page<Post> searchPublicPosts(String query, Pageable pageable) {
        if (query == null || query.isBlank()) {
            throw new BadRequestException("Search query must not be blank");
        }
        // PUBLIC post privacy does not make legacy group content public (see canView).
        return filterVisible(postRepository.findByContentContainingIgnoreCaseAndPrivacy(
                query, Privacy.PUBLIC, pageable), CurrentUserContext.getUserId());
    }

    /** Share/repost — creates a new post that references the original; original.shareCount is incremented. */
    public Post sharePost(String id, ShareRequest request) {
        Post original = getPost(id);
        String currentUserId = blankToNull(CurrentUserContext.getUserId());
        if (currentUserId == null) {
            throw new UnauthorizedException("Authentication required");
        }
        if (!canView(original, currentUserId)) {
            throw new ResourceNotFoundException("Post not found");
        }
        // SE214-60: a permanently closed, relocated, or non-active Place rejects new interactions,
        // including reposting an intermediate share whose ancestor is linked to that Place.
        if (postRepository.isInteractionClosed(original.getId())) {
            throw new PostPayloadFailure(409, "PLACE_CLOSED", "Place no longer accepts interactions");
        }
        if (request.content() != null) {
            rejectIfProfane(request.content());
        }
        Privacy privacy = request.privacy() != null ? request.privacy() : Privacy.PUBLIC;
        // Sharing doesn't collect a custom audience list (ShareRequest has no such
        // field) — CUSTOM would always fail the non-empty-audience check below,
        // which is an intentional simplification: use a regular post for that.
        validatePrivacyAudience(privacy, Collections.emptyList());

        Post share = Post.builder()
                .authorId(currentUserId)
                .content(request.content())
                .privacy(privacy)
                .sharedPostId(id)
                .build();
        Post saved = postRepository.save(share);

        original.setShareCount(original.getShareCount() + 1);
        postRepository.save(original);

        PostCreatedEvent event = new PostCreatedEvent(
                saved.getId(), saved.getAuthorId(), saved.getGroupId(), saved.getPageId(),
                saved.getPrivacy().name(), Instant.now());
        kafkaTemplate.send(KafkaTopics.POST_CREATED, saved.getId(), event);

        return saved;
    }

    public void incrementCommentCount(String postId) {
        postRepository.findById(postId).ifPresent(post -> {
            post.setCommentCount(post.getCommentCount() + 1);
            postRepository.save(post);
        });
    }

    public void decrementCommentCount(String postId, int delta) {
        if (delta <= 0) {
            return;
        }
        postRepository.findById(postId).ifPresent(post -> {
            post.setCommentCount(Math.max(0, post.getCommentCount() - delta));
            postRepository.save(post);
        });
    }

    /** Atomic in SQL, so concurrent events and unrelated Post saves cannot lose an update. */
    public void applyReactionDelta(String postId, boolean removed) {
        postRepository.addReactionDelta(postId, removed ? -1 : 1);
    }

    /** Upper bound on candidate posts read for one back-fill, so one call stays cheap. */
    static final int RECENT_VISIBLE_SCAN_LIMIT = 500;

    /**
     * Newest posts of an author that the viewer may read, used to fill a new follower's
     * feed. Same privacy rule as every other read: PUBLIC for a follower, FRIENDS only
     * for a friend. The limit applies after the access check: privacies the viewer can
     * never read are excluded in SQL, and further pages are read until {@code limit}
     * readable posts are found or the author has no more posts.
     */
    public List<Post> getRecentVisibleByAuthor(String authorId, String viewerId, int limit) {
        int size = Math.max(1, Math.min(limit, 50));
        String viewer = blankToNull(viewerId);
        Set<Privacy> privacies = candidatePrivacies(authorId, viewer);
        Pageable pageable = org.springframework.data.domain.PageRequest.of(0, size,
                org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt")
                        .and(org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "id")));
        var visible = new java.util.LinkedHashMap<String, Post>();
        var lookup = memoizedRelationshipLookup(viewer);
        int scanned = 0;
        while (scanned < RECENT_VISIBLE_SCAN_LIMIT) {
            var slice = postRepository.findByAuthorIdAndPrivacyIn(authorId, privacies, pageable);
            for (Post post : slice.getContent()) {
                if (canView(post, viewer, lookup)) {
                    visible.putIfAbsent(post.getId(), post);
                    if (visible.size() == size) {
                        return List.copyOf(visible.values());
                    }
                }
            }
            scanned += slice.getNumberOfElements();
            if (!slice.hasNext() || slice.getNumberOfElements() == 0) {
                break;
            }
            pageable = pageable.next();
        }
        return List.copyOf(visible.values());
    }

    /** Newest PUBLIC reviews by other people. The feed reads them back through the viewer-checked batch. */
    public List<String> getRecentPublicReviewIds(String viewerId, int limit) {
        return postRepository.findRecentPublicReviewIds(viewerId, Math.max(1, Math.min(limit, 50)));
    }

    /** Privacies that can possibly be readable by this viewer; canView still decides per post. */
    private Set<Privacy> candidatePrivacies(String authorId, String viewer) {
        if (viewer == null) {
            return Set.of(Privacy.PUBLIC);
        }
        if (viewer.equals(authorId)) {
            return Set.of(Privacy.values());
        }
        List<String> friendIds = userServiceClient.getFriendIds(authorId);
        return friendIds != null && friendIds.contains(viewer)
                ? Set.of(Privacy.PUBLIC, Privacy.FRIENDS, Privacy.CUSTOM)
                : Set.of(Privacy.PUBLIC, Privacy.CUSTOM);
    }

    /** Driven by moderation-service's ContentRemovedEvent — idempotent, a no-op if already gone. */
    @org.springframework.transaction.annotation.Transactional
    public void removeForModeration(String postId) {
        postRepository.findById(postId).ifPresent(post -> {
            java.util.Optional<String> reviewPlaceId = placeLinkedPosts == null
                    ? java.util.Optional.empty()
                    : placeLinkedPosts.reviewPlaceId(postId);
            postRepository.delete(post);
            if (reviewPlaceId.isPresent()) {
                postRepository.flush();
                placeLinkedPosts.recalculateAttributeSummary(reviewPlaceId.get());
            }
        });
    }

    private void rejectIfProfane(String content) {
        if (ProfanityFilter.containsProfanity(content)) {
            throw new BadRequestException("Content violates community guidelines");
        }
    }

    private void validatePrivacyAudience(Privacy privacy, List<String> customAudienceUserIds) {
        if (privacy == Privacy.CUSTOM && (customAudienceUserIds == null || customAudienceUserIds.isEmpty())) {
            throw new BadRequestException("CUSTOM privacy requires at least one user in customAudienceUserIds");
        }
    }

    private void publishTagged(String postId, String authorId, String taggedUserId) {
        PostTaggedEvent event = new PostTaggedEvent(postId, authorId, taggedUserId, Instant.now());
        kafkaTemplate.send(KafkaTopics.POST_TAGGED, taggedUserId, event);
    }

    /** Author always sees their own post regardless of privacy; enforces 2-way block for all posts (#226). */
    private boolean canView(Post post, String viewerId) {
        return canView(post, viewerId, authorId -> lookupRelationship(authorId, viewerId));
    }

    private boolean canView(Post post, String viewerId,
                            Function<String, com.socialapp.post.client.PostRelationshipClient.Relationship> relationshipLookup) {
        if (postRepository.isUnpublished(post.getId())) {
            return false;
        }
        boolean isAuthor = viewerId != null && post.getAuthorId().equals(viewerId);
        // Legacy group posts: group-service (and with it group membership/visibility)
        // was removed from SE214 P0, so membership can no longer be verified.
        // Fail closed — only the author keeps read access; the row is preserved.
        if (post.getGroupId() != null && !post.getGroupId().isBlank() && !isAuthor) {
            return false;
        }
        if (isAuthor) {
            return true;
        }
        if (post.getPrivacy() == Privacy.PRIVATE) {
            return false;
        }
        var relationship = viewerId == null ? null : relationshipLookup.apply(post.getAuthorId());
        if (viewerId != null && (relationship == null || relationship.blocked())) {
            return false;
        }
        return switch (post.getPrivacy()) {
            case PUBLIC -> true;
            case PRIVATE -> false;
            // The relationship above already answers this; the author's whole friend list is not needed.
            case FRIENDS -> relationship != null && relationship.friends();
            case CUSTOM -> viewerId != null && post.getCustomAudienceUserIds().contains(viewerId);
        };
    }

    /**
     * Filters a page down to what the viewer may see. totalElements is kept from
     * the original (pre-filter) page rather than recomputed — same trade-off the
     * codebase already accepts elsewhere (myManagedPages): a page may
     * come back with fewer items than its reported size, but pagination stays
     * simple and doesn't require a second privacy-aware count query.
     */
    private Page<Post> filterVisible(Page<Post> page, String viewerId) {
        String viewer = blankToNull(viewerId);
        var lookup = memoizedRelationshipLookup(viewer);
        List<Post> visible = page.getContent().stream()
                .filter(post -> canView(post, viewer, lookup))
                .toList();
        return new PageImpl<>(visible, page.getPageable(), page.getTotalElements());
    }
}
