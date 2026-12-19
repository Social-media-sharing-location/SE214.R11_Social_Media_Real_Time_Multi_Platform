package com.socialapp.chat.repository;

import com.socialapp.chat.document.Conversation;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

import java.util.List;

public interface ConversationRepository extends MongoRepository<Conversation, String>, ConversationUpdates {

    List<Conversation> findByParticipantIdsContaining(String userId);

    /**
     * Personal 1-1 conversations of the pair (Fanpage conversations excluded). Returns a list so
     * pairs holding legacy duplicate conversations before deterministic ids were introduced still
     * resolve cleanly to the oldest record instead of failing on multiple results.
     */
    @Query("{ 'type': 'PRIVATE', 'fanpageId': null, 'participantIds': { $all: [?0, ?1], $size: 2 } }")
    List<Conversation> findPrivateConversations(String user1Id, String user2Id);

    /** SE214-44: conversations in which the Fanpage itself takes part (listed for its current managers). */
    List<Conversation> findByFanpageIdAndParticipantIdsContaining(String fanpageId, String participantId);
}
