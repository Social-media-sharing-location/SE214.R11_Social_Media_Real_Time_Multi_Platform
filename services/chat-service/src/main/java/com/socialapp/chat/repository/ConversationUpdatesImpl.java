package com.socialapp.chat.repository;

import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.ConversationType;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.Instant;
import java.util.Optional;

/** Picked up by Spring Data as the {@link ConversationUpdates} fragment of {@link ConversationRepository}. */
@RequiredArgsConstructor
public class ConversationUpdatesImpl implements ConversationUpdates {

    private final MongoTemplate mongo;

    @Override
    public void updateLastMessage(String conversationId, String preview, Instant sentAt) {
        mongo.updateFirst(byId(conversationId),
                new Update().set("lastMessagePreview", preview).set("lastMessageAt", sentAt), Conversation.class);
    }

    @Override
    public void updateLastMessagePreview(String conversationId, String preview) {
        mongo.updateFirst(byId(conversationId), new Update().set("lastMessagePreview", preview), Conversation.class);
    }

    @Override
    public void updateLastReadAt(String conversationId, String reader, Instant readAt) {
        mongo.updateFirst(byId(conversationId), new Update().max("lastReadAt." + reader, readAt), Conversation.class);
    }

    @Override
    public Optional<Conversation> removeGroupMember(String conversationId, String userId) {
        Query query = Query.query(Criteria.where("_id").is(conversationId)
                .and("type").is(ConversationType.GROUP)
                .and("participantIds").is(userId));
        return Optional.ofNullable(mongo.findAndModify(query, new Update().pull("participantIds", userId),
                FindAndModifyOptions.options().returnNew(true), Conversation.class));
    }

    @Override
    public boolean transferGroupOwner(String conversationId, String expectedOwnerId, String newOwnerId) {
        Query query = Query.query(Criteria.where("_id").is(conversationId)
                .and("ownerId").is(expectedOwnerId)
                .and("participantIds").is(newOwnerId));
        return mongo.updateFirst(query, new Update().set("ownerId", newOwnerId), Conversation.class)
                .getMatchedCount() == 1;
    }

    @Override
    public void deleteGroupIfEmpty(String conversationId) {
        mongo.remove(Query.query(Criteria.where("_id").is(conversationId)
                .and("type").is(ConversationType.GROUP)
                .and("participantIds").size(0)), Conversation.class);
    }

    private static Query byId(String conversationId) {
        return Query.query(Criteria.where("_id").is(conversationId));
    }
}
