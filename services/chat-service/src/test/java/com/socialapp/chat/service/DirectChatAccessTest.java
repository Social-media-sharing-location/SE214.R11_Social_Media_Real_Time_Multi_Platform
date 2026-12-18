package com.socialapp.chat.service;

import com.socialapp.chat.client.ChatFanpageClient;
import com.socialapp.chat.client.UserRelationshipClient;
import com.socialapp.chat.client.UserRelationshipClient.Relationship;
import com.socialapp.chat.document.ChatRequest;
import com.socialapp.chat.document.ChatRequestStatus;
import com.socialapp.chat.document.Conversation;
import com.socialapp.chat.document.ConversationType;
import com.socialapp.chat.repository.ChatRequestRepository;
import com.socialapp.common.exception.ApiException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.ServiceUnavailableException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** SE214-44: friendship, chat requests, Fanpage rights and Block decide who may open or write in a DM. */
class DirectChatAccessTest {

    private final UserRelationshipClient relationships = mock(UserRelationshipClient.class);
    private final ChatFanpageClient fanpages = mock(ChatFanpageClient.class);
    private final ChatRequestRepository requests = mock(ChatRequestRepository.class);
    private final DirectChatAccess access = new DirectChatAccess(relationships, fanpages, requests);

    @Test
    void ac1_friendsMayOpenAPersonalConversation() {
        when(relationships.get("a", "b")).thenReturn(new Relationship(false, true));
        assertThatCode(() -> access.requireCanOpenPersonal("a", "b")).doesNotThrowAnyException();
    }

    @Test
    void ac1_strangerOrFollowerNeedsAnAcceptedRequest() {
        // A Follow is not a friendship: user-service answers friends=false for follow-only pairs.
        when(relationships.get("s", "u")).thenReturn(new Relationship(false, false));
        assertCode(() -> access.requireCanOpenPersonal("s", "u"), DirectChatAccess.CHAT_REQUEST_REQUIRED);

        when(requests.existsPersonalBetween("s", "u", ChatRequestStatus.ACCEPTED)).thenReturn(true);
        assertThatCode(() -> access.requireCanOpenPersonal("s", "u")).doesNotThrowAnyException();
    }

    @Test
    void ac2_blockWinsOverAcceptedRequestAndLookupsFailClosed() {
        when(relationships.get("s", "u")).thenReturn(new Relationship(true, false));
        when(requests.existsPersonalBetween("s", "u", ChatRequestStatus.ACCEPTED)).thenReturn(true);
        assertCode(() -> access.requireCanOpenPersonal("s", "u"), DirectChatAccess.BLOCKED);

        when(relationships.get("x", "y")).thenThrow(new RuntimeException("user-service down"));
        assertThatThrownBy(() -> access.requireCanOpenPersonal("x", "y")).isInstanceOf(ServiceUnavailableException.class);
        when(relationships.get("x", "z")).thenReturn(null);
        assertThatThrownBy(() -> access.requireFriends("x", "z")).isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void groupMembersMustAllBeFriends() {
        when(relationships.get("a", "b")).thenReturn(new Relationship(false, true));
        when(relationships.get("a", "s")).thenReturn(new Relationship(false, false));
        assertThatCode(() -> access.requireFriends("a", "b")).doesNotThrowAnyException();
        assertCode(() -> access.requireFriends("a", "s"), DirectChatAccess.CHAT_REQUEST_REQUIRED);
    }

    @Test
    void fanpageSenderMustManageAnOfficialFanpage() {
        when(fanpages.chatAccess("page", "manager")).thenReturn(new ChatFanpageClient.ChatAccess(true, true));
        when(fanpages.chatAccess("page", "outsider")).thenReturn(new ChatFanpageClient.ChatAccess(true, false));
        when(fanpages.chatAccess("unverified", "manager")).thenReturn(new ChatFanpageClient.ChatAccess(false, true));
        when(fanpages.chatAccess("down", "manager")).thenThrow(new RuntimeException("fanpage-service down"));

        assertThatCode(() -> access.requireFanpageSender("page", "manager")).doesNotThrowAnyException();
        assertCode(() -> access.requireFanpageSender("page", "outsider"), DirectChatAccess.FANPAGE_CHAT_NOT_ALLOWED);
        assertCode(() -> access.requireFanpageSender("unverified", "manager"), DirectChatAccess.FANPAGE_CHAT_NOT_ALLOWED);
        assertThatThrownBy(() -> access.requireFanpageSender("down", "manager")).isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void fanpageConversationBelongsToTheFanpageAndRevokesFormerManagers() {
        Conversation conv = conversation("dm-page:page:u", "page", "req-p", "page", "u");
        when(requests.findById("req-p")).thenReturn(Optional.of(request("req-p", "page", ChatRequestStatus.ACCEPTED)));
        when(relationships.get("manager", "u")).thenReturn(new Relationship(false, false));
        when(relationships.get("colleague", "u")).thenReturn(new Relationship(false, false));
        when(fanpages.chatAccess("page", "manager")).thenReturn(new ChatFanpageClient.ChatAccess(true, true));
        when(fanpages.chatAccess("page", "colleague")).thenReturn(new ChatFanpageClient.ChatAccess(true, true));
        when(fanpages.chatAccess("page", "u")).thenReturn(new ChatFanpageClient.ChatAccess(true, false));

        // Both managers act as the Fanpage; the customer acts as themselves while the Fanpage is Official.
        assertThat(access.requireCanSend(conv, "manager")).isEqualTo("page");
        assertThat(access.requireCanSend(conv, "colleague")).isEqualTo("page");
        assertThat(access.requireCanSend(conv, "u")).isEqualTo("u");

        // Manager removed -> immediately refused for reading and sending.
        when(fanpages.chatAccess("page", "manager")).thenReturn(new ChatFanpageClient.ChatAccess(true, false));
        assertThatThrownBy(() -> access.requireMember(conv, "manager")).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> access.requireCanSend(conv, "manager")).isInstanceOf(ForbiddenException.class);

        // Block between colleague and user stops sending.
        when(relationships.get("colleague", "u")).thenReturn(new Relationship(true, false));
        assertCode(() -> access.requireCanSend(conv, "colleague"), DirectChatAccess.BLOCKED);

        // Fanpage loses Official status -> customer can still read history but cannot send new messages.
        when(fanpages.chatAccess("page", "u")).thenReturn(new ChatFanpageClient.ChatAccess(false, false));
        assertThat(access.requireMember(conv, "u")).isEqualTo("u");
        assertCode(() -> access.requireCanSend(conv, "u"), DirectChatAccess.FANPAGE_CHAT_NOT_ALLOWED);
    }

    @Test
    void deliveryTargetsIncludeCurrentManagersAndNeverLeakOnLookupFailure() {
        Conversation conv = conversation("dm-page:page:u", "page", "req-p", "page", "u");
        when(fanpages.chatManagers("page")).thenReturn(List.of("m1", "m2"));
        assertThat(access.deliveryTargets(conv)).containsExactly("u", "m1", "m2");

        // Lookup failure: the stored message still reaches the user; nobody else is guessed.
        when(fanpages.chatManagers("page")).thenThrow(new RuntimeException("down"));
        assertThat(access.deliveryTargets(conv)).containsExactly("u");

        Conversation personal = conversation("dm:a:b", null, null, "a", "b");
        assertThat(access.deliveryTargets(personal)).containsExactly("a", "b");
    }

    @Test
    void groupMessagesNeedMembershipAndNoBlockWithAnyOtherMember() {
        Conversation group = group();
        when(relationships.get("s", "a")).thenReturn(new Relationship(false, true));
        when(relationships.get("s", "c")).thenReturn(new Relationship(false, true));
        assertThat(access.requireCanSend(group, "s")).isEqualTo("s");
        assertThatThrownBy(() -> access.requireCanSend(group, "outsider")).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void groupSendIsRefusedWhenAnyMemberPairIsBlockedInEitherDirection() {
        Conversation group = group();
        // relationships.get(x, y) reports a Block in either direction (user-service), so (s, a) covers both.
        when(relationships.get("s", "a")).thenReturn(new Relationship(true, false));
        when(relationships.get("s", "c")).thenReturn(new Relationship(false, true));
        assertCode(() -> access.requireCanSend(group, "s"), DirectChatAccess.BLOCKED);

        // The blocked user (a) sending is refused the same way: the lookup is for the pair (a, s).
        when(relationships.get("a", "s")).thenReturn(new Relationship(true, false));
        when(relationships.get("a", "c")).thenReturn(new Relationship(false, true));
        assertCode(() -> access.requireCanSend(group, "a"), DirectChatAccess.BLOCKED);
    }

    @Test
    void groupSendFailsClosedWhenTheRelationshipCannotBeChecked() {
        Conversation group = group();
        when(relationships.get("s", "a")).thenThrow(new RuntimeException("user-service down"));
        when(relationships.get("s", "c")).thenReturn(new Relationship(false, true));
        assertThatThrownBy(() -> access.requireCanSend(group, "s")).isInstanceOf(ServiceUnavailableException.class);

        org.mockito.Mockito.doReturn(null).when(relationships).get("s", "a");
        assertThatThrownBy(() -> access.requireCanSend(group, "s")).isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void presenceBlockCheckFailsClosedAndReadReceiptsCheckFailsSafe() {
        when(relationships.get("alice", "blocked")).thenReturn(new Relationship(true, false));
        when(relationships.get("alice", "friend")).thenReturn(new Relationship(false, true));
        when(relationships.get("alice", "down")).thenThrow(new RuntimeException("user-service down"));

        assertThat(access.isBlockedOrUnavailable("alice", "blocked")).isTrue();
        assertThat(access.isBlockedOrUnavailable("alice", "friend")).isFalse();
        assertThat(access.isBlockedOrUnavailable("alice", "down")).isTrue();
        assertThat(access.isBlockedOrUnavailable("alice", "alice")).isFalse();

        when(relationships.readReceipts("alice-off")).thenReturn(new UserRelationshipClient.ReadReceipts(false));
        when(relationships.readReceipts("alice-on")).thenReturn(new UserRelationshipClient.ReadReceipts(true));
        when(relationships.readReceipts("alice-err")).thenThrow(new RuntimeException("user-service down"));

        assertThat(access.isReadReceiptsEnabled("alice-off")).isFalse();
        assertThat(access.isReadReceiptsEnabled("alice-on")).isTrue();
        assertThat(access.isReadReceiptsEnabled("alice-err")).isTrue();
    }

    private static Conversation group() {
        return Conversation.builder()
                .id("g")
                .type(ConversationType.GROUP)
                .participantIds(new ArrayList<>(List.of("s", "a", "c")))
                .build();
    }

    private static Conversation conversation(String id, String fanpageId, String requestId, String a, String b) {
        return Conversation.builder()
                .id(id)
                .type(ConversationType.PRIVATE)
                .fanpageId(fanpageId)
                .chatRequestId(requestId)
                .participantIds(new ArrayList<>(List.of(a, b)))
                .build();
    }

    private static ChatRequest request(String id, String fanpageId, ChatRequestStatus status) {
        return ChatRequest.builder()
                .id(id)
                .senderId("manager")
                .fanpageId(fanpageId)
                .recipientId("u")
                .status(status)
                .build();
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
        assertThatThrownBy(call)
                .isInstanceOf(ForbiddenException.class)
                .satisfies(error -> assertThat(((ApiException) error).getCode()).isEqualTo(code));
    }
}
