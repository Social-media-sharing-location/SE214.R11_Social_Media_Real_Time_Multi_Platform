package com.socialapp.post.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.dto.PageResponse;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.UnauthorizedException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.dto.CreatePostRequest;
import com.socialapp.post.dto.PlaceLinkedPostPayload;
import com.socialapp.post.dto.PostView;
import com.socialapp.post.dto.ShareRequest;
import com.socialapp.post.dto.UpdatePostRequest;
import com.socialapp.post.entity.Post;
import com.socialapp.post.service.PlaceLinkedPostService;
import com.socialapp.post.service.PostService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

@RestController
@RequestMapping("/api/posts")
@RequiredArgsConstructor
public class PostController {

    private final PostService postService;
    private final ObjectMapper objectMapper;
    private final PlaceLinkedPostService placeLinkedPosts;

    @PostMapping
    public ResponseEntity<?> createPost(
            @RequestBody JsonNode body,
            @RequestHeader(name = "Idempotency-Key", required = false) String key,
            @RequestHeader(name = "X-Fanpage-Id", required = false) String fanpageHeader,
            @RequestParam(required = false) String actingFanpageId) {
        String effectiveFanpage = resolveNonBlankFanpage(actingFanpageId, fanpageHeader);
        boolean hasBodyPageId = body != null && body.has("pageId") && !body.get("pageId").isNull()
                && !body.get("pageId").asText().isBlank();
        if ((effectiveFanpage != null || hasBodyPageId)
                && body != null && "REVIEW".equals(body.path("postType").textValue())) {
            if (!CurrentUserContext.isAuthenticated()) throw new UnauthorizedException("Authentication required");
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(new PostPayloadError(
                            false,
                            "Fanpage identity cannot create REVIEW posts (BR-10, AT-48)",
                            "FANPAGE_REVIEW_FORBIDDEN",
                            Instant.now()));
        }
        if (PlaceLinkedPostPayload.isTyped(body)) {
            if (!CurrentUserContext.isAuthenticated()) throw new UnauthorizedException("Authentication required");
            if (effectiveFanpage != null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(new PostPayloadError(
                                false,
                                "Fanpage identity cannot create place-linked user posts (BR-10)",
                                "PERMISSION_DENIED",
                                Instant.now()));
            }
            var error = PlaceLinkedPostPayload.validationError(body);
            if (error.isPresent()) {
                return ResponseEntity.unprocessableEntity()
                        .body(new PostPayloadError(false, "Invalid place-linked Post payload", error.get(), Instant.now()));
            }
            if (key == null || key.isBlank() || key.length() > 128) {
                throw new BadRequestException("Idempotency-Key is required for place-linked Posts");
            }
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(ApiResponse.success(placeLinkedPosts.create(body, key)));
        }
        rejectActorFields(body);
        Post post = postService.createPost(bindLegacy(body, CreatePostRequest.class));
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Post created", post));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getPost(
            @PathVariable String id,
            @RequestParam(required = false) String actingFanpageId,
            @RequestHeader(name = "X-Fanpage-Id", required = false) String fanpageHeader) {
        String effectiveFanpage = PostAudienceController.resolveFanpageContext(actingFanpageId, fanpageHeader);
        var typed = placeLinkedPosts.read(id, CurrentUserContext.getUserId(), effectiveFanpage);
        if (typed.isPresent()) {
            return ResponseEntity.ok()
                    .cacheControl(org.springframework.http.CacheControl.noStore().cachePrivate())
                    .body(ApiResponse.success(typed.get()));
        }
        if (!CurrentUserContext.isAuthenticated()) throw new UnauthorizedException("Authentication required for legacy Posts");
        return ResponseEntity.ok(ApiResponse.success(postService.getVisiblePost(id, CurrentUserContext.getUserId())));
    }

    @GetMapping("/search")
    public ResponseEntity<ApiResponse<PageResponse<PostView>>> search(
            @RequestParam String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        validatePagination(page, size);
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return ResponseEntity.ok(ApiResponse.success(PageResponse.from(postService.searchPublicPostViews(q, pageable))));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updatePost(
            @PathVariable String id,
            @RequestBody JsonNode body,
            @RequestHeader(name = "Idempotency-Key", required = false) String key,
            @RequestHeader(name = "X-Fanpage-Id", required = false) String fanpageHeader,
            @RequestParam(required = false) String actingFanpageId) {
        if (resolveNonBlankFanpage(actingFanpageId, fanpageHeader) != null) {
            throw new ForbiddenException("PERMISSION_DENIED", "Fanpage cannot edit user posts");
        }
        rejectActorFields(body);
        if (placeLinkedPosts != null && placeLinkedPosts.isTyped(id)) {
            String storedType = placeLinkedPosts.postType(id);
            if ("REVIEW".equals(storedType) && key != null && PlaceLinkedPostPayload.isTyped(body)) {
                if (!CurrentUserContext.isAuthenticated()) throw new UnauthorizedException("Authentication required");
                return ResponseEntity.ok(ApiResponse.success("Post updated", placeLinkedPosts.updateReview(id, body, key)));
            }
            String currentUser = CurrentUserContext.getUserId();
            if (currentUser == null || currentUser.isBlank()) {
                throw new UnauthorizedException("Authentication required");
            }
            if (!placeLinkedPosts.canActorReadTypedPost(id, currentUser)) {
                throw new com.socialapp.post.service.PostPayloadFailure(404, "RESOURCE_NOT_FOUND", "Post not found");
            }
            if ("REVIEW".equals(storedType)
                    && placeLinkedPosts.postAuthor(id).map(author -> !author.equals(currentUser)).orElse(false)) {
                throw new ForbiddenException("PERMISSION_DENIED", "Only the author can update this review");
            }
            throw new com.socialapp.post.service.PostPayloadFailure(
                    409, "USE_TYPED_PATCH", "Place-linked Posts must be updated through their typed PATCH endpoint");
        }
        if (PlaceLinkedPostPayload.isTyped(body)) throw new BadRequestException("Legacy PUT cannot change place-linked Post fields");
        return ResponseEntity.ok(ApiResponse.success("Post updated", postService.updatePost(id, bindLegacy(body, UpdatePostRequest.class))));
    }

    private static String resolveNonBlankFanpage(String query, String header) {
        String a = query == null || query.isBlank() ? null : query.trim();
        String b = header == null || header.isBlank() ? null : header.trim();
        if (a != null && b != null && !a.equals(b)) {
            throw new BadRequestException("Conflicting actingFanpageId and X-Fanpage-Id");
        }
        return a != null ? a : b;
    }

    private static void rejectActorFields(JsonNode body) {
        if (body.has("authorId") || body.has("raterId")) throw new BadRequestException("Actor fields are server-controlled");
    }

    private <T> T bindLegacy(JsonNode body, Class<T> type) {
        if (!body.isObject()) throw new BadRequestException("Expected a Post object");
        try {
            return objectMapper.treeToValue(body, type);
        } catch (JsonProcessingException ex) {
            throw new BadRequestException("Invalid legacy Post payload");
        }
    }

    private record PostPayloadError(boolean success, String message, String code, Instant timestamp) {}

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deletePost(
            @PathVariable String id,
            @RequestHeader(name = "X-Fanpage-Id", required = false) String fanpageHeader,
            @RequestParam(required = false) String actingFanpageId) {
        if (resolveNonBlankFanpage(actingFanpageId, fanpageHeader) != null) {
            throw new ForbiddenException("PERMISSION_DENIED", "Fanpage cannot delete user posts");
        }
        postService.deletePost(id);
        return ResponseEntity.ok(ApiResponse.success("Post deleted", null));
    }

    @GetMapping("/author/{authorId}")
    public ResponseEntity<ApiResponse<PageResponse<PostView>>> getByAuthor(
            @PathVariable String authorId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        validatePagination(page, size);
        Pageable pageable = PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("pinned"), Sort.Order.desc("createdAt")));
        return ResponseEntity.ok(ApiResponse.success(PageResponse.from(postService.getPostViewsByAuthor(authorId, pageable))));
    }

    @PutMapping("/{id}/pin")
    public ResponseEntity<ApiResponse<Post>> pinPost(@PathVariable String id) {
        return ResponseEntity.ok(ApiResponse.success("Post pinned", postService.pinPost(id)));
    }

    @DeleteMapping("/{id}/pin")
    public ResponseEntity<ApiResponse<Post>> unpinPost(@PathVariable String id) {
        return ResponseEntity.ok(ApiResponse.success("Post unpinned", postService.unpinPost(id)));
    }

    @PostMapping("/{id}/share")
    public ResponseEntity<ApiResponse<Post>> sharePost(@PathVariable String id, @RequestBody ShareRequest request) {
        Post shared = postService.sharePost(id, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Post shared", shared));
    }

    @GetMapping("/page/{pageId}")
    public ResponseEntity<ApiResponse<PageResponse<PostView>>> getByPage(
            @PathVariable String pageId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        validatePagination(page, size);
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        return ResponseEntity.ok(ApiResponse.success(PageResponse.from(postService.getPostViewsByPage(pageId, pageable))));
    }

    @GetMapping("/batch")
    public ResponseEntity<ApiResponse<List<PostView>>> getBatch(@RequestParam String ids) {
        List<String> idList = Arrays.stream(ids.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        return ResponseEntity.ok(ApiResponse.success(postService.getVisiblePostViewsByIds(idList, CurrentUserContext.getUserId())));
    }

    private static void validatePagination(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new BadRequestException("Invalid pagination parameters: page must be >= 0 and size must be between 1 and 100");
        }
    }
}
