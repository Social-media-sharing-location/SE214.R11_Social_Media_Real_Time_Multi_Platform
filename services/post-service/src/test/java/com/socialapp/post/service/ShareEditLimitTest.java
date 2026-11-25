package com.socialapp.post.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** SE214-63 / PB-02 patchShare: 2 shared content/media edits, no-op, idempotency, version, Place and schema rules. */
class ShareEditLimitTest {
    /** PB-02 Error.details properties. */
    private static final Set<String> CONTRACT_DETAILS = Set.of("currentVersion", "editCount", "retryAt", "businessStatus");
    /** PB-02 Error.code enum codes reachable from patchShare. */
    private static final Set<String> CONTRACT_CODES = Set.of("UNAUTHENTICATED", "PERMISSION_DENIED", "PLACE_NOT_FOUND",
            "RESOURCE_NOT_FOUND", "BAD_REQUEST", "INVALID_POST_PAYLOAD", "PLACE_CLOSED", "SHARE_EDIT_LIMIT_REACHED",
            "CONCURRENT_MODIFICATION", "IDEMPOTENCY_KEY_REUSED");

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final PlaceLinkedPostRepository posts = mock(PlaceLinkedPostRepository.class);
    private final PostMediaClient media = mock(PostMediaClient.class);
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final Instant now = Instant.parse("2026-11-23T00:00:00Z");
    private final PostRelationshipClient relationships = mock(PostRelationshipClient.class);
    private final PlaceLinkedPostService service = new PlaceLinkedPostService(posts, media, accounts,
            relationships, mapper, Clock.fixed(now, ZoneOffset.UTC), mock(TransactionTemplate.class));
    private String privacy = "FRIENDS";

    @BeforeEach
    void setup() {
        CurrentUserContext.setForTests("actor", List.of("USER"));
        when(accounts.get(anyString())).thenAnswer(call -> ApiResponse.success(new PostAccountClient.Account(call.getArgument(0), "ACTIVE")));
        when(posts.replay(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        when(posts.mediaUrls("share")).thenReturn(List.of("https://media/old"));
        when(media.get("old")).thenReturn(ApiResponse.success(new PostMediaClient.Media("old", "actor", "https://media/old", "image/jpeg")));
        when(media.get("new")).thenReturn(ApiResponse.success(new PostMediaClient.Media("new", "actor", "https://media/new", "image/png")));
        when(posts.updateShare(eq("share"), any(), anyLong(), any())).thenReturn(1);
        place("ACTIVE", "ACTIVE");
        share(0, 1, "PUBLISHED");
    }

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
    }

    private void place(String recordStatus, String businessStatus) {
        var row = Optional.of(Map.<String, Object>of("id", "place", "record_status", recordStatus,
                "business_status", businessStatus, "primary_category_id", "cafe"));
        when(posts.place("place")).thenReturn(row);
        when(posts.placeSnapshot("place")).thenReturn(row);
    }

    private void share(int editCount, long version, String status) {
        share("SHARE", "actor", editCount, version, status);
    }

    private void share(String type, String author, int editCount, long version, String status) {
        var row = new HashMap<String, Object>();
        row.put("id", "share");
        row.put("post_type", type);
        row.put("author_id", author);
        row.put("publish_status", status);
        row.put("place_id", "place");
        row.put("place_proposal_id", null);
        row.put("privacy", privacy);
        row.put("content", "Nice cafe");
        row.put("edit_count", "SHARE".equals(type) ? editCount : null);
        row.put("version", version);
        when(posts.findForUpdate("share")).thenReturn(Optional.of(row));
    }

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, int status, String code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
            assertThat(failure.code()).isEqualTo(code).isIn(CONTRACT_CODES);
            assertThat(failure.status()).isEqualTo(status);
            assertThat(CONTRACT_DETAILS).containsAll(failure.details().keySet());
        });
    }

    @Test
    void contentAndMediaChangedInOneSaveConsumeExactlyOneEdit() throws Exception {
        var result = service.updateShare("share", json("{\"expectedVersion\":1,\"content\":\"Better\",\"mediaIds\":[\"new\"]}"), "k1");

        assertThat(result.path("postId").asText()).isEqualTo("share");
        assertThat(result.path("editCount").asInt()).isEqualTo(1);
        assertThat(result.path("remainingEdits").asInt()).isEqualTo(1);
        assertThat(result.path("version").asLong()).isEqualTo(2);
        assertThat(result.path("content").asText()).isEqualTo("Better");
        assertThat(result.path("mediaUrls").get(0).asText()).isEqualTo("https://media/new");
        verify(posts, times(1)).updateShare("share", "Better", 1L, now);
        verify(posts).updatePostMedia("share", List.of("https://media/new"));
        verify(posts).lock("update-share:actor:k1");
        verify(posts).remember(eq("actor"), eq("UPDATE_SHARE"), eq("k1"), anyString(), eq(200), anyString());
    }

    @Test
    void mediaOnlyChangeReplacesAllMediaKeepsContentAndCountsOnce() throws Exception {
        share(1, 2, "PUBLISHED");
        var result = service.updateShare("share", json("{\"expectedVersion\":2,\"mediaIds\":[]}"), "k-media");
        assertThat(result.path("editCount").asInt()).isEqualTo(2);
        assertThat(result.path("remainingEdits").asInt()).isZero();
        assertThat(result.path("version").asLong()).isEqualTo(3);
        verify(posts).updateShare("share", "Nice cafe", 2L, now);
        verify(posts).updatePostMedia("share", List.of());
    }

    @Test
    void saveWithoutEffectiveChangeDoesNotConsumeAnEditEvenAtTheLimit() throws Exception {
        for (int edits = 0; edits <= 2; edits++) {
            share(edits, edits + 1L, "PUBLISHED");
            // "old" resolves to the URL already stored, so neither content nor media effectively changes.
            var result = service.updateShare("share",
                    json("{\"expectedVersion\":" + (edits + 1) + ",\"content\":\"Nice cafe\",\"mediaIds\":[\"old\"]}"), "noop-" + edits);
            assertThat(result.path("editCount").asInt()).isEqualTo(edits);
            assertThat(result.path("version").asLong()).isEqualTo(edits + 1L);
        }
        verify(posts, never()).updateShare(any(), any(), anyLong(), any());
        verify(posts, never()).updatePostMedia(any(), any());
    }

    @Test
    void thirdEditIsRejectedWithEditCount() throws Exception {
        share(2, 3, "PUBLISHED");
        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":3,\"content\":\"Third\"}"), "k3"),
                409, "SHARE_EDIT_LIMIT_REACHED");
        assertThatThrownBy(() -> service.updateShare("share", json("{\"expectedVersion\":3,\"content\":\"Third\"}"), "k3b"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, failure -> assertThat(failure.details()).containsEntry("editCount", 2));
        verify(posts, never()).updateShare(any(), any(), anyLong(), any());
        verify(posts, never()).remember(any(), any(), any(), any(), anyInt(), any());
    }

    @Test
    void staleExpectedVersionIsRejectedWithCurrentVersion() throws Exception {
        share(1, 2, "PUBLISHED");
        assertThatThrownBy(() -> service.updateShare("share", json("{\"expectedVersion\":1,\"content\":\"Stale\"}"), "stale"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
                    assertThat(failure.status()).isEqualTo(409);
                    assertThat(failure.code()).isEqualTo("CONCURRENT_MODIFICATION");
                    assertThat(failure.details()).containsEntry("currentVersion", 2L);
                    assertThat(CONTRACT_DETAILS).containsAll(failure.details().keySet());
                });
        verify(posts, never()).updateShare(any(), any(), anyLong(), any());
    }

    @Test
    void lostAtomicUpdateRaceIsReportedAsLimitOrConcurrentModification() throws Exception {
        share(1, 2, "PUBLISHED");
        when(posts.updateShare(eq("share"), any(), anyLong(), any())).thenReturn(0);
        when(posts.shareEditState("share")).thenReturn(Optional.of(Map.of("edit_count", 2, "version", 3L)));
        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":2,\"content\":\"Race\"}"), "race-1"), 409, "SHARE_EDIT_LIMIT_REACHED");

        when(posts.shareEditState("share")).thenReturn(Optional.of(Map.of("edit_count", 1, "version", 5L)));
        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":2,\"content\":\"Race\"}"), "race-2"), 409, "CONCURRENT_MODIFICATION");
        verify(posts, never()).updatePostMedia(any(), any());
        verify(posts, never()).remember(any(), any(), any(), any(), anyInt(), any());
    }

    @Test
    void sameKeySamePayloadReplaysStoredResponseAndDifferentPayloadOrTargetIsRejected() throws Exception {
        var body = json("{\"expectedVersion\":1,\"content\":\"Better\"}");
        var first = service.updateShare("share", body, "same");
        var hash = ArgumentCaptor.forClass(String.class);
        var stored = ArgumentCaptor.forClass(String.class);
        verify(posts).remember(eq("actor"), eq("UPDATE_SHARE"), eq("same"), hash.capture(), eq(200), stored.capture());

        when(posts.replay("actor", "UPDATE_SHARE", "same"))
                .thenReturn(Optional.of(Map.of("request_hash", hash.getValue(), "body", stored.getValue())));
        assertThat(service.updateShare("share", json("{ \"content\" : \"Better\", \"expectedVersion\" : 1 }"), "same")).isEqualTo(first);
        verify(posts, times(1)).updateShare(any(), any(), anyLong(), any());

        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":1,\"content\":\"Other\"}"), "same"), 409, "IDEMPOTENCY_KEY_REUSED");
        assertCode(() -> service.updateShare("other-share", body, "same"), 409, "IDEMPOTENCY_KEY_REUSED");
        verify(posts, times(1)).updateShare(any(), any(), anyLong(), any());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"content":"x"}                                        | missing expectedVersion
            {"expectedVersion":null,"content":"x"}                 | null expectedVersion
            {"expectedVersion":0,"content":"x"}                    | expectedVersion below minimum
            {"expectedVersion":1.5,"content":"x"}                  | fractional expectedVersion
            {"expectedVersion":"1","content":"x"}                  | string expectedVersion
            {"expectedVersion":1}                                  | neither content nor mediaIds
            {"expectedVersion":1,"content":""}                     | empty content
            {"expectedVersion":1,"content":"   "}                  | whitespace-only content
            {"expectedVersion":1,"mediaIds":["a","a"]}             | duplicate mediaIds
            {"expectedVersion":1,"mediaIds":"a"}                   | mediaIds not an array
            {"expectedVersion":1,"mediaIds":[""]}                  | empty media id
            {"expectedVersion":1,"placeId":"place","content":"x"}  | additional placeId even if unchanged
            {"expectedVersion":1,"placeId":"elsewhere","content":"x"} | additional placeId change
            {"expectedVersion":1,"postType":"SHARE","content":"x"} | additional postType
            {"expectedVersion":1,"placeProposalId":"p","content":"x"} | additional placeProposalId
            {"expectedVersion":1,"visibility":"FRIENDS","content":"x"} | additional visibility
            {"expectedVersion":1,"review":{"authorScore":5},"content":"x"} | review-only field
            {"expectedVersion":1,"authorId":"other","content":"x"} | identity injection
            []                                                     | not an object
            """)
    void sharePatchSchemaViolationsAre422InvalidPostPayload(String body, String reason) throws Exception {
        assertCode(() -> service.updateShare("share", json(body), "bad"), 422, "INVALID_POST_PAYLOAD");
        verify(posts, never()).findForUpdate(any());
        verify(posts, never()).updateShare(any(), any(), anyLong(), any());
    }

    @Test
    void twentyUniqueMediaIdsAreAllowedButTwentyOneAreNot() throws Exception {
        var ids = new StringBuilder();
        for (int i = 0; i < 21; i++) {
            ids.append(i == 0 ? "" : ",").append("\"m").append(i).append('"');
            when(media.get("m" + i)).thenReturn(ApiResponse.success(new PostMediaClient.Media("m" + i, "actor", "https://media/m" + i, "image/png")));
        }
        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":1,\"mediaIds\":[" + ids + "]}"), "m21"), 422, "INVALID_POST_PAYLOAD");
        String twenty = ids.substring(0, ids.lastIndexOf(","));
        assertThat(service.updateShare("share", json("{\"expectedVersion\":1,\"mediaIds\":[" + twenty + "]}"), "m20")
                .path("mediaUrls").size()).isEqualTo(20);
    }

    @Test
    void emptyingBothContentAndMediaIsRejected() throws Exception {
        when(posts.mediaUrls("share")).thenReturn(List.of());
        var row = new HashMap<>(posts.findForUpdate("share").orElseThrow());
        row.put("content", null);
        when(posts.findForUpdate("share")).thenReturn(Optional.of(row));
        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":1,\"mediaIds\":[]}"), "empty"), 422, "INVALID_POST_PAYLOAD");
    }

    @Test
    void placeIsCheckedBeforeWriting() throws Exception {
        var patch = json("{\"expectedVersion\":1,\"content\":\"Better\"}");

        place("ACTIVE", "TEMPORARILY_CLOSED");
        assertThat(service.updateShare("share", patch, "temp").path("editCount").asInt()).isEqualTo(1);

        for (String closed : new String[]{"PERMANENTLY_CLOSED", "RELOCATED"}) {
            place("ACTIVE", closed);
            assertThatThrownBy(() -> service.updateShare("share", patch, "closed-" + closed))
                    .isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
                        assertThat(failure.status()).isEqualTo(409);
                        assertThat(failure.code()).isEqualTo("PLACE_CLOSED");
                        assertThat(failure.details()).isEqualTo(Map.of("businessStatus", closed));
                    });
        }

        place("ARCHIVED", "ACTIVE");
        assertCode(() -> service.updateShare("share", patch, "archived"), 404, "PLACE_NOT_FOUND");
        place("MERGED", "ACTIVE");
        assertCode(() -> service.updateShare("share", patch, "merged"), 404, "PLACE_NOT_FOUND");
        when(posts.place("place")).thenReturn(Optional.empty());
        when(posts.placeSnapshot("place")).thenReturn(Optional.empty());
        assertCode(() -> service.updateShare("share", patch, "missing-place"), 404, "PLACE_NOT_FOUND");
        verify(posts, times(1)).updateShare(any(), any(), anyLong(), any());
    }

    @Test
    void staleVersionIsReportedBeforePlaceStatus() throws Exception {
        place("ACTIVE", "PERMANENTLY_CLOSED");
        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":9,\"content\":\"x\"}"), "order"), 409, "CONCURRENT_MODIFICATION");
    }

    @Test
    void ownershipTypeAndStateAreEnforced() throws Exception {
        var patch = json("{\"expectedVersion\":1,\"content\":\"Better\"}");
        // Someone who may read the SHARE learns it exists (403); anyone else gets the same 404 as a read.
        privacy = "PUBLIC";
        share("SHARE", "someone-else", 0, 1, "PUBLISHED");
        when(relationships.get("someone-else", "actor")).thenReturn(new PostRelationshipClient.Relationship(false, false));
        assertCode(() -> service.updateShare("share", patch, "a"), 403, "PERMISSION_DENIED");
        privacy = "FRIENDS";
        share("SHARE", "someone-else", 0, 1, "PUBLISHED");
        assertCode(() -> service.updateShare("share", patch, "a-friends"), 404, "RESOURCE_NOT_FOUND");
        when(relationships.get("someone-else", "actor")).thenReturn(new PostRelationshipClient.Relationship(false, true));
        assertCode(() -> service.updateShare("share", patch, "a-friend"), 403, "PERMISSION_DENIED");
        when(relationships.get("someone-else", "actor")).thenReturn(new PostRelationshipClient.Relationship(true, false));
        assertCode(() -> service.updateShare("share", patch, "a-blocked"), 404, "RESOURCE_NOT_FOUND");
        // An unpublished SHARE of someone else is not revealed either.
        share("SHARE", "someone-else", 0, 1, "PENDING_PLACE");
        assertCode(() -> service.updateShare("share", patch, "a-pending"), 404, "RESOURCE_NOT_FOUND");

        share("REVIEW", "actor", 0, 1, "PUBLISHED");
        assertCode(() -> service.updateShare("share", patch, "b"), 404, "RESOURCE_NOT_FOUND");

        for (String status : new String[]{"DELETED", "PENDING_PLACE", "PUBLISHING", "DISCARDED"}) {
            share(0, 1, status);
            assertCode(() -> service.updateShare("share", patch, "state-" + status), 404, "RESOURCE_NOT_FOUND");
        }

        when(posts.findForUpdate("missing")).thenReturn(Optional.empty());
        assertCode(() -> service.updateShare("missing", patch, "e"), 404, "RESOURCE_NOT_FOUND");

        share(0, 1, "PUBLISHED");
        when(accounts.get("actor")).thenReturn(ApiResponse.success(new PostAccountClient.Account("actor", "BANNED")));
        assertCode(() -> service.updateShare("share", patch, "h"), 403, "PERMISSION_DENIED");
        verify(posts, never()).updateShare(any(), any(), anyLong(), any());
    }

    @Test
    void keyAndAuthenticationAreRequired() throws Exception {
        var patch = json("{\"expectedVersion\":1,\"content\":\"x\"}");
        assertCode(() -> service.updateShare("share", patch, null), 400, "BAD_REQUEST");
        assertCode(() -> service.updateShare("share", patch, "k".repeat(129)), 400, "BAD_REQUEST");
        CurrentUserContext.clearForTests();
        assertCode(() -> service.updateShare("share", patch, "k"), 401, "UNAUTHENTICATED");
        verifyNoInteractions(posts);
    }

    @Test
    void mediaAndContentFollowCreateRules() throws Exception {
        when(media.get("foreign")).thenReturn(ApiResponse.success(new PostMediaClient.Media("foreign", "other", "https://media/f", "image/png")));
        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":1,\"mediaIds\":[\"foreign\"]}"), "m1"), 403, "PERMISSION_DENIED");

        when(media.get("doc")).thenReturn(ApiResponse.success(new PostMediaClient.Media("doc", "actor", "https://media/d", "application/pdf")));
        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":1,\"mediaIds\":[\"doc\"]}"), "m2"), 422, "INVALID_POST_PAYLOAD");

        when(media.get("gone")).thenReturn(ApiResponse.error("not found"));
        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":1,\"mediaIds\":[\"gone\"]}"), "m3"), 422, "INVALID_POST_PAYLOAD");

        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":1,\"content\":\"what the fuck\"}"), "p1"), 422, "INVALID_POST_PAYLOAD");
        verify(posts, never()).updateShare(any(), any(), anyLong(), any());
    }

    @Test
    void genericTypedUpdateDispatchesShares() throws Exception {
        when(posts.postType("share")).thenReturn(Optional.of("SHARE"));
        assertThat(service.update("share", json("{\"expectedVersion\":1,\"content\":\"Better\"}"), "dispatch").path("editCount").asInt()).isEqualTo(1);
    }

    @Test
    void reorderingTheSameMediaIsNotAChangeAndConsumesNoEdit() throws Exception {
        when(posts.mediaUrls("share")).thenReturn(List.of("https://media/new", "https://media/old"));
        var result = service.updateShare("share", json("{\"expectedVersion\":1,\"mediaIds\":[\"old\",\"new\"]}"), "reorder");
        assertThat(result.path("editCount").asInt()).isZero();
        verify(posts, never()).updateShare(any(), any(), anyLong(), any());
    }

    @Test
    void placeRowIsNotLockedWhileMediaIsResolvedAndIsLockedBeforeTheWrite() throws Exception {
        var inOrder = org.mockito.Mockito.inOrder(posts, media);
        service.updateShare("share", json("{\"expectedVersion\":1,\"mediaIds\":[\"new\"]}"), "lock-order");
        inOrder.verify(posts).placeSnapshot("place");
        inOrder.verify(media).get("new");
        inOrder.verify(posts).place("place");
        inOrder.verify(posts).updateShare(eq("share"), any(), anyLong(), any());
    }

    @Test
    void invalidMediaNeverTakesTheExclusivePlaceLock() throws Exception {
        when(media.get("gone")).thenReturn(ApiResponse.success(null));
        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":1,\"mediaIds\":[\"gone\"]}"), "bad-media"),
                422, "INVALID_POST_PAYLOAD");
        verify(posts, never()).place(anyString());
    }
}
