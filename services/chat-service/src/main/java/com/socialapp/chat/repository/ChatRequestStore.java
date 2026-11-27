package com.socialapp.chat.repository;

import com.socialapp.chat.document.ChatRequest;
import com.socialapp.chat.document.ChatRequestStatus;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;

/** Atomic chat-request state transitions; the PENDING condition is part of the write itself (SE214-44). */
@Component
public class ChatRequestStore {

    private final MongoTemplate mongo;

    public ChatRequestStore(MongoTemplate mongo) {
        this.mongo = mongo;
    }

    /** PENDING -> {@code target}, for the recipient only. Empty when another call already decided it. */
    public Optional<ChatRequest> decide(String requestId, String recipientId, ChatRequestStatus target, Instant at) {
        Query query = Query.query(Criteria.where("_id").is(requestId)
                .and("recipientId").is(recipientId)
                .and("status").is(ChatRequestStatus.PENDING));
        Update update = new Update().set("status", target).set("respondedAt", at);
        return Optional.ofNullable(mongo.findAndModify(
                query, update, FindAndModifyOptions.options().returnNew(true), ChatRequest.class));
    }

    /** Records the opened conversation once; a concurrent accept that got there first keeps its value. */
    public void attachConversation(String requestId, String conversationId) {
        Query query = Query.query(Criteria.where("_id").is(requestId).and("conversationId").is(null));
        mongo.updateFirst(query, new Update().set("conversationId", conversationId), ChatRequest.class);
    }

    /** If a crossing personal PENDING request existed in the opposite direction, settle it to ACCEPTED too. */
    public void settleReversePersonal(String senderId, String recipientId, String conversationId, Instant at) {
        Query query = Query.query(Criteria.where("senderKey").is(ChatRequest.senderKey(senderId, null))
                .and("recipientId").is(recipientId)
                .and("status").is(ChatRequestStatus.PENDING));
        Update update = new Update()
                .set("status", ChatRequestStatus.ACCEPTED)
                .set("respondedAt", at)
                .set("conversationId", conversationId);
        mongo.updateFirst(query, update, ChatRequest.class);
    }
}
