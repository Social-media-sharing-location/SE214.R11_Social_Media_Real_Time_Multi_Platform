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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** SE214-63: SHARE edit limit (2 shared content/media edits), no-op, idempotency and immutability rules. */
class ShareEditLimitTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final PlaceLinkedPostRepository posts = mock(PlaceLinkedPostRepository.class);
    private final PostMediaClient media = mock(PostMediaClient.class);
    private final PostAccountClient accounts = mock(PostAccountClient.class);
    private final Instant now = Instant.parse("2026-11-23T00:00:00Z");
    private final PlaceLinkedPostService service = new PlaceLinkedPostService(posts, media, accounts,
            mock(PostRelationshipClient.class), mapper, Clock.fixed(now, ZoneOffset.UTC));

    @BeforeEach
    void setup() {
        CurrentUserContext.setForTests("actor", List.of("USER"));
        when(accounts.get(anyString())).thenAnswer(call -> ApiResponse.success(new PostAccountClient.Account(call.getArgument(0), "ACTIVE")));
        when(posts.replay(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        when(posts.mediaUrls("share")).thenReturn(List.of("https://media/old"));
        when(media.get("old")).thenReturn(ApiResponse.success(new PostMediaClient.Media("old", "actor", "https://media/old", "image/jpeg")));
        when(media.get("new")).thenReturn(ApiResponse.success(new PostMediaClient.Media("new", "actor", "https://media/new", "image/png")));
        when(posts.updateShare(eq("share"), any(), anyLong(), any())).thenReturn(1);
        share(0, 1, "PUBLISHED");
    }

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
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
        row.put("privacy", "FRIENDS");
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
            assertThat(failure.code()).isEqualTo(code);
            assertThat(failure.status()).isEqualTo(status);
        });
    }

    @Test
    void contentAndMediaChangedInOneSaveConsumeExactlyOneEdit() throws Exception {
        var result = service.updateShare("share", json("{\"content\":\"Better\",\"mediaIds\":[\"new\"]}"), "k1");

        assertThat(result.path("postId").asText()).isEqualTo("share");
        assertThat(result.path("postType").asText()).isEqualTo("SHARE");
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
    void mediaOnlyChangeKeepsContentAndCountsOnce() throws Exception {
        share(1, 2, "PUBLISHED");
        var result = service.updateShare("share", json("{\"mediaIds\":[]}"), "k-media");
        assertThat(result.path("editCount").asInt()).isEqualTo(2);
        assertThat(result.path("remainingEdits").asInt()).isZero();
        verify(posts).updateShare("share", "Nice cafe", 2L, now);
        verify(posts).updatePostMedia("share", List.of());
    }

    @Test
    void saveWithoutEffectiveChangeDoesNotConsumeAnEditEvenAtTheLimit() throws Exception {
        for (int edits = 0; edits <= 2; edits++) {
            share(edits, edits + 1L, "PUBLISHED");
            // "old" resolves to the URL already stored, so neither content nor media effectively changes.
            var result = service.updateShare("share",
                    json("{\"content\":\"Nice cafe\",\"mediaIds\":[\"old\"],\"placeId\":\"place\",\"postType\":\"SHARE\"}"),
                    "noop-" + edits);
            assertThat(result.path("editCount").asInt()).isEqualTo(edits);
            assertThat(result.path("version").asLong()).isEqualTo(edits + 1L);
        }
        verify(posts, never()).updateShare(any(), any(), anyLong(), any());
        verify(posts, never()).updatePostMedia(any(), any());
    }

    @Test
    void thirdEditIsRejectedWithEditCount() throws Exception {
        share(2, 3, "PUBLISHED");
        assertThatThrownBy(() -> service.updateShare("share", json("{\"content\":\"Third\"}"), "k3"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
                    assertThat(failure.status()).isEqualTo(409);
                    assertThat(failure.code()).isEqualTo("SHARE_EDIT_LIMIT_REACHED");
                    assertThat(failure.details()).containsEntry("editCount", 2);
                });
        verify(posts, never()).updateShare(any(), any(), anyLong(), any());
        verify(posts, never()).remember(any(), any(), any(), any(), anyInt(), any());
    }

    @Test
    void lostAtomicUpdateRaceIsReportedAsLimitOrConcurrentModification() throws Exception {
        share(1, 2, "PUBLISHED");
        when(posts.updateShare(eq("share"), any(), anyLong(), any())).thenReturn(0);
        when(posts.shareEditState("share")).thenReturn(Optional.of(Map.of("edit_count", 2, "version", 3L)));
        assertCode(() -> service.updateShare("share", json("{\"content\":\"Race\"}"), "race-1"), 409, "SHARE_EDIT_LIMIT_REACHED");

        when(posts.shareEditState("share")).thenReturn(Optional.of(Map.of("edit_count", 1, "version", 5L)));
        assertCode(() -> service.updateShare("share", json("{\"content\":\"Race\"}"), "race-2"), 409, "CONCURRENT_MODIFICATION");
        verify(posts, never()).updatePostMedia(any(), any());
        verify(posts, never()).remember(any(), any(), any(), any(), anyInt(), any());
    }

    @Test
    void sameKeySamePayloadReplaysStoredResponseAndDifferentPayloadOrTargetIsRejected() throws Exception {
        var body = json("{\"content\":\"Better\"}");
        var first = service.updateShare("share", body, "same");
        var hash = ArgumentCaptor.forClass(String.class);
        var stored = ArgumentCaptor.forClass(String.class);
        verify(posts).remember(eq("actor"), eq("UPDATE_SHARE"), eq("same"), hash.capture(), eq(200), stored.capture());

        when(posts.replay("actor", "UPDATE_SHARE", "same"))
                .thenReturn(Optional.of(Map.of("request_hash", hash.getValue(), "body", stored.getValue())));
        assertThat(service.updateShare("share", json("{ \"content\" : \"Better\" }"), "same")).isEqualTo(first);
        verify(posts, times(1)).updateShare(any(), any(), anyLong(), any());

        assertCode(() -> service.updateShare("share", json("{\"content\":\"Other\"}"), "same"), 409, "IDEMPOTENCY_KEY_REUSED");
        assertCode(() -> service.updateShare("other-share", body, "same"), 409, "IDEMPOTENCY_KEY_REUSED");
        verify(posts, times(1)).updateShare(any(), any(), anyLong(), any());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"placeId":"elsewhere","content":"x"}              | IMMUTABLE_FIELD
            {"placeId":null,"content":"x"}                     | IMMUTABLE_FIELD
            {"postType":"REVIEW","content":"x"}                | IMMUTABLE_FIELD
            {"placeProposalId":"proposal","content":"x"}       | IMMUTABLE_FIELD
            {"visibility":"PUBLIC","content":"x"}              | IMMUTABLE_FIELD
            {"review":{"authorScore":5},"content":"x"}         | INVALID_POST_PAYLOAD
            {"authorScore":5}                                  | INVALID_POST_PAYLOAD
            {"expectedVersion":0,"content":"x"}               | INVALID_POST_PAYLOAD
            {"content":" "}                                    | INVALID_POST_PAYLOAD
            {"mediaIds":["a","a"]}                             | INVALID_POST_PAYLOAD
            {"expectedVersion":1}                              | INVALID_POST_PAYLOAD
            {}                                                 | INVALID_POST_PAYLOAD
            """)
    void immutableAndInvalidFieldsAreRejectedWith422(String body, String code) throws Exception {
        assertCode(() -> service.updateShare("share", json(body), "bad"), 422, code);
        verify(posts, never()).updateShare(any(), any(), anyLong(), any());
    }

    @Test
    void emptyingBothContentAndMediaIsRejected() throws Exception {
        when(posts.mediaUrls("share")).thenReturn(List.of());
        var row = new HashMap<>(posts.findForUpdate("share").orElseThrow());
        row.put("content", null);
        when(posts.findForUpdate("share")).thenReturn(Optional.of(row));
        assertCode(() -> service.updateShare("share", json("{\"mediaIds\":[]}"), "empty"), 422, "INVALID_POST_PAYLOAD");
    }

    @Test
    void ownershipTypeStateAndVersionAreEnforced() throws Exception {
        var patch = json("{\"content\":\"Better\"}");
        share("SHARE", "someone-else", 0, 1, "PUBLISHED");
        assertCode(() -> service.updateShare("share", patch, "a"), 403, "PERMISSION_DENIED");

        share("REVIEW", "actor", 0, 1, "PUBLISHED");
        assertCode(() -> service.updateShare("share", patch, "b"), 404, "RESOURCE_NOT_FOUND");

        share(0, 1, "DELETED");
        assertCode(() -> service.updateShare("share", patch, "c"), 404, "RESOURCE_NOT_FOUND");

        share(0, 1, "PENDING_PLACE");
        assertCode(() -> service.updateShare("share", patch, "d"), 409, "INVALID_POST_STATE");

        when(posts.findForUpdate("missing")).thenReturn(Optional.empty());
        assertCode(() -> service.updateShare("missing", patch, "e"), 404, "RESOURCE_NOT_FOUND");

        share(0, 3, "PUBLISHED");
        assertCode(() -> service.updateShare("share", json("{\"expectedVersion\":2,\"content\":\"x\"}"), "f"), 409, "CONCURRENT_MODIFICATION");
        assertThat(service.updateShare("share", json("{\"expectedVersion\":3,\"content\":\"x\"}"), "g").path("version").asLong()).isEqualTo(4);

        when(accounts.get("actor")).thenReturn(ApiResponse.success(new PostAccountClient.Account("actor", "BANNED")));
        assertCode(() -> service.updateShare("share", patch, "h"), 403, "PERMISSION_DENIED");
    }

    @Test
    void keyAndAuthenticationAreRequired() throws Exception {
        assertCode(() -> service.updateShare("share", json("{\"content\":\"x\"}"), null), 400, "BAD_REQUEST");
        assertCode(() -> service.updateShare("share", json("{\"content\":\"x\"}"), "k".repeat(129)), 400, "BAD_REQUEST");
        CurrentUserContext.clearForTests();
        assertCode(() -> service.updateShare("share", json("{\"content\":\"x\"}"), "k"), 401, "UNAUTHENTICATED");
        verifyNoInteractions(posts);
    }

    @Test
    void mediaAndContentFollowCreateRules() throws Exception {
        when(media.get("foreign")).thenReturn(ApiResponse.success(new PostMediaClient.Media("foreign", "other", "https://media/f", "image/png")));
        assertCode(() -> service.updateShare("share", json("{\"mediaIds\":[\"foreign\"]}"), "m1"), 403, "PERMISSION_DENIED");

        when(media.get("doc")).thenReturn(ApiResponse.success(new PostMediaClient.Media("doc", "actor", "https://media/d", "application/pdf")));
        assertCode(() -> service.updateShare("share", json("{\"mediaIds\":[\"doc\"]}"), "m2"), 422, "INVALID_POST_PAYLOAD");

        when(media.get("gone")).thenReturn(ApiResponse.error("not found"));
        assertCode(() -> service.updateShare("share", json("{\"mediaIds\":[\"gone\"]}"), "m3"), 422, "INVALID_POST_PAYLOAD");

        assertCode(() -> service.updateShare("share", json("{\"content\":\"what the fuck\"}"), "p1"), 422, "INVALID_POST_PAYLOAD");
        verify(posts, never()).updateShare(any(), any(), anyLong(), any());
    }

    @Test
    void genericTypedUpdateDispatchesShares() throws Exception {
        when(posts.postType("share")).thenReturn(Optional.of("SHARE"));
        assertThat(service.update("share", json("{\"content\":\"Better\"}"), "dispatch").path("editCount").asInt()).isEqualTo(1);
    }
}
