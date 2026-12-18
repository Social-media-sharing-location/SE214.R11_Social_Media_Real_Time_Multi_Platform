package com.socialapp.post.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.event.CommentDeletedEvent;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.dto.PlacePatchRequest;
import com.socialapp.post.dto.ProposalDecisionPayload;
import com.socialapp.post.event.PostEventListener;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PlaceReadRepository;
import com.socialapp.post.repository.ProposalDecisionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProposalDecisionAndRelocationUnitTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @AfterEach
    void clear() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void proposalApprovalAcceptsOptionalAreaIdAndPriceLevelAndValidatesAgainstCatalog_235() throws Exception {
        ProposalDecisionRepository proposals = mock(ProposalDecisionRepository.class);
        PlaceLinkedPostRepository posts = mock(PlaceLinkedPostRepository.class);
        PostAccountClient accounts = mock(PostAccountClient.class);
        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
        Instant now = Instant.parse("2026-12-18T10:00:00Z");
        ProposalDecisionService service = new ProposalDecisionService(
                proposals, posts, accounts, mapper, txManager, Clock.fixed(now, ZoneOffset.UTC));

        CurrentUserContext.setForTests("admin-1", List.of("ADMIN"));
        when(accounts.get("admin-1")).thenReturn(ApiResponse.success(
                new PostAccountClient.Account("admin-1", "ACTIVE", List.of("ADMIN"))));
        when(proposals.replay(anyString(), anyString())).thenReturn(Optional.empty());

        Map<String, Object> pendingProposal = new HashMap<>();
        pendingProposal.put("id", "prop-1");
        pendingProposal.put("proposer_id", "user-1");
        pendingProposal.put("name", "Quán Mới");
        pendingProposal.put("primary_category_id", "cafe");
        pendingProposal.put("address", "12 Nguyễn Huệ, Q.1");
        pendingProposal.put("latitude", 10.77);
        pendingProposal.put("longitude", 106.70);
        pendingProposal.put("status", "PENDING");
        when(proposals.lockProposal("prop-1")).thenReturn(Optional.of(pendingProposal));
        when(proposals.response(any(), eq(mapper))).thenReturn(mapper.createObjectNode().put("status", "APPROVED"));
        when(proposals.areaExists("hcm-quan-1")).thenReturn(true);
        when(proposals.areaExists("unknown-area")).thenReturn(false);

        // Valid areaId + priceLevel (case-insensitive)
        var okBody = mapper.readTree("{\"decision\":\"APPROVE\",\"areaId\":\" HCM-Quan-1 \",\"priceLevel\":\"moderate\"}");
        service.decide("prop-1", okBody, "key-ok");
        verify(proposals).approve(eq(pendingProposal), anyString(), any(), eq("hcm-quan-1"), eq("MODERATE"), eq("admin-1"), eq(now));

        // Unknown areaId -> 422 INVALID_PROPOSAL_PAYLOAD
        var badAreaBody = mapper.readTree("{\"decision\":\"APPROVE\",\"areaId\":\"unknown-area\",\"priceLevel\":\"BUDGET\"}");
        assertThatThrownBy(() -> service.decide("prop-1", badAreaBody, "key-bad-area"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, ex -> {
                    assertThat(ex.status()).isEqualTo(422);
                    assertThat(ex.code()).isEqualTo("INVALID_PROPOSAL_PAYLOAD");
                });

        // Invalid priceLevel -> 422 INVALID_PROPOSAL_PAYLOAD
        var badPriceBody = mapper.readTree("{\"decision\":\"APPROVE\",\"priceLevel\":\"SUPER_CHEAP\"}");
        assertThatThrownBy(() -> ProposalDecisionPayload.validate(badPriceBody))
                .isInstanceOfSatisfying(PostPayloadFailure.class, ex -> {
                    assertThat(ex.status()).isEqualTo(422);
                    assertThat(ex.code()).isEqualTo("INVALID_PROPOSAL_PAYLOAD");
                });

        // Explicit null areaId / priceLevel is accepted
        ProposalDecisionPayload.validate(mapper.readTree("{\"decision\":\"APPROVE\",\"areaId\":null,\"priceLevel\":null}"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void patchPlaceOnRelocatedPlaceThrows409PlaceStateConflict_230() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), eq("place-relocated")))
                .thenReturn(java.util.Collections.singletonList(new String[]{"cafe", "RELOCATED"}));
        PlaceReadRepository repo = new PlaceReadRepository(jdbc, "public");

        assertThatThrownBy(() -> repo.update("place-relocated", new PlacePatchRequest("New Name", null, null, "ACTIVE", null)))
                .isInstanceOfSatisfying(ConflictException.class, ex -> {
                    assertThat(ex.getStatus().value()).isEqualTo(409);
                    assertThat(ex.getCode()).isEqualTo("PLACE_STATE_CONFLICT");
                });
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void postEventListenerDecrementsCommentCountForTopLevelPostDeletesOnly_236() {
        PostService postService = mock(PostService.class);
        PostEventListener listener = new PostEventListener(postService);

        listener.onCommentDeleted(new CommentDeletedEvent("c1", "POST", "post-1", null, 1, Instant.now()));
        verify(postService).decrementCommentCount("post-1", 1);

        // Replies and non-POST targets must not decrement post commentCount
        listener.onCommentDeleted(new CommentDeletedEvent("c2", "POST", "post-1", "c1", 0, Instant.now()));
        listener.onCommentDeleted(new CommentDeletedEvent("c3", "POST", "post-1", "c1", 1, Instant.now()));
        listener.onCommentDeleted(new CommentDeletedEvent("c4", "REEL", "reel-1", null, 1, Instant.now()));
        listener.onCommentDeleted(new CommentDeletedEvent("c5", "POST", "post-2", null, 0, Instant.now()));

        verify(postService, never()).decrementCommentCount(eq("post-2"), any(Integer.class));
        verify(postService, never()).decrementCommentCount(eq("reel-1"), any(Integer.class));
    }
}
