package com.socialapp.post.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.event.PostCreatedEvent;
import com.socialapp.common.event.PlaceModerationEvent;
import com.socialapp.common.event.PostDiscardedEvent;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.ProposalDecisionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Component
public class ProposalPostProcessor {
    private final ProposalDecisionRepository proposals;
    private final PlaceLinkedPostRepository posts;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;
    private final Clock clock;

    @Autowired
    public ProposalPostProcessor(ProposalDecisionRepository proposals, PlaceLinkedPostRepository posts,
                                  ObjectMapper mapper, PlatformTransactionManager transactions) {
        this(proposals, posts, mapper, transactions, Clock.systemUTC());
    }

    ProposalPostProcessor(ProposalDecisionRepository proposals, PlaceLinkedPostRepository posts,
                           ObjectMapper mapper, PlatformTransactionManager transactions, Clock clock) {
        this.proposals = proposals;
        this.posts = posts;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${post.proposal-processing.delay-ms:1000}")
    public void drain() {
        for (int i = 0; i < 20 && processNext(); i++) { /* One transaction per Post. */ }
    }

    public boolean processNext() {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            var candidate = proposals.nextJob();
            if (candidate.isEmpty()) return false;
            var job = candidate.get();
            String proposalId = (String) job.get("proposal_id");
            String place = (String) job.get("place_id");
            // Match typed creation: Place row before author/Place advisory lock.
            // The job row serializes oldest-first processing of this Proposal.
            Map<String,Object> target = place == null ? null : posts.place(place).orElseThrow();
            var pending = proposals.nextPost(proposalId);
            Instant now = clock.instant();
            if (pending.isEmpty()) {
                proposals.complete(proposalId, now);
                return true;
            }
            var post = pending.get();
            String id = (String) post.get("id");
            String author = (String) post.get("author_id");
            if ("REJECT".equals(job.get("decision"))) {
                discard(job, post, "PROPOSAL_REJECTED", (String) job.get("reason"), null, now);
                return true;
            }
            boolean review = "REVIEW".equals(post.get("post_type"));
            String businessStatus = (String) target.get("business_status");
            if (!"ACTIVE".equals(target.get("record_status")) || !("ACTIVE".equals(businessStatus)
                    || (!review && "TEMPORARILY_CLOSED".equals(businessStatus)))) {
                discard(job, post, "PLACE_CLOSED", "Place no longer accepts this Post type", null, now);
                return true;
            }
            if (review) {
                posts.lock("review:" + author + ":" + place);
                var last = posts.lastReview(author, place);
                Instant retryAt = last.map(time -> time.plus(Duration.ofDays(30))).orElse(null);
                if (retryAt != null && now.isBefore(retryAt)) {
                    discard(job, post, "REVIEW_COOLDOWN", "REVIEW requires 30 days between publications", retryAt, now);
                    return true;
                }
                for (var answer : posts.attributes(id)) {
                    String attrId = (String) answer.get("attributeId");
                    if (!posts.attributeAllowedForPlace(place, attrId)
                            && !posts.attributeAllowed((String) target.get("primary_category_id"), attrId)) {
                        discard(job, post, "INVALID_ATTRIBUTE", "Review attributes no longer match the Place category", null, now);
                        return true;
                    }
                }
            }
            proposals.publish(id, place, now);
            if (review) {
                proposals.ledger(id, author, place, now);
                posts.recalculateAttributeSummary(place);
            }
            posts.enqueue(id, json(new PostCreatedEvent(id, author, null, null, (String) post.get("privacy"), now)));
            String eventId = UUID.randomUUID().toString();
            proposals.moderationEvent(eventId, PlaceModerationEvent.PENDING_POST_PUBLISHED, id,
                    json(new PlaceModerationEvent(eventId, PlaceModerationEvent.PENDING_POST_PUBLISHED, author,
                            (String) job.get("actor_id"), "POST", id, "APPROVED", null, now)));
            return true;
        }));
    }

    private void discard(Map<String,Object> job, Map<String,Object> post, String code, String reason, Instant retryAt, Instant now) {
        String id = (String) post.get("id");
        proposals.discard(id, reason, now);
        String eventId = UUID.randomUUID().toString();
        var event = new PostDiscardedEvent(eventId, id, (String) job.get("proposal_id"), (String) post.get("author_id"),
                (String) job.get("actor_id"), code, reason, retryAt, ((Number) post.get("version")).longValue() + 1, now);
        proposals.discardEvent(eventId, id, json(event));
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException failure) { throw new IllegalStateException(failure); }
    }
}
