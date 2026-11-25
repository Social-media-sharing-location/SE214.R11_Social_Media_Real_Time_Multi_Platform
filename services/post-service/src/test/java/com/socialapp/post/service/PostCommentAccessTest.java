package com.socialapp.post.service;

import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.enums.Privacy;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.client.PostRelationshipClient.Relationship;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.entity.Post;
import com.socialapp.post.repository.PostRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Comment access per viewer role. {@code commentAccess} guards new interactions,
 * {@code commentReadAccess} guards reading the comment history.
 */
@ExtendWith(MockitoExtension.class)
class PostCommentAccessTest {

    private static final String AUTHOR = "author";
    private static final String FRIEND = "friend";
    private static final String FOLLOWER = "follower";
    private static final String STRANGER = "stranger";
    private static final String BLOCKED = "blocked";

    @Mock
    private PostRepository posts;
    @Mock
    private UserServiceClient users;
    @Mock
    private FanpageAuthorizationClient fanpages;
    @Mock
    private PostRelationshipClient relationships;

    private PostService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        service = new PostService(posts, mock(KafkaTemplate.class), users, fanpages);
        ReflectionTestUtils.setField(service, "typedRelationships", relationships);
        // Follow-only is not a friendship: user-service reports neither friend nor block.
        lenient().when(relationships.get(AUTHOR, FRIEND)).thenReturn(new Relationship(false, true));
        lenient().when(relationships.get(AUTHOR, FOLLOWER)).thenReturn(new Relationship(false, false));
        lenient().when(relationships.get(AUTHOR, STRANGER)).thenReturn(new Relationship(false, false));
        lenient().when(relationships.get(AUTHOR, BLOCKED)).thenReturn(new Relationship(true, false));
        lenient().when(users.getFriendIds(AUTHOR)).thenReturn(List.of(FRIEND));
    }

    private Post post(String id, Privacy privacy, boolean placeLinked, boolean closed) {
        Post post = Post.builder().id(id).authorId(AUTHOR).content("c").mediaUrls(List.of()).privacy(privacy)
                .customAudienceUserIds(List.of()).taggedUserIds(List.of()).build();
        when(posts.findById(id)).thenReturn(Optional.of(post));
        lenient().when(posts.isPlaceLinked(id)).thenReturn(placeLinked);
        lenient().when(posts.isInteractionClosed(id)).thenReturn(closed);
        return post;
    }

    private boolean canComment(String id, String viewer) {
        return service.commentAccess(id, viewer).accessible();
    }

    private boolean canRead(String id, String viewer) {
        return service.commentReadAccess(id, viewer).accessible();
    }

    @Test
    void friendsShareOrReview_onlyAuthorAndFriendMayReadOrComment() {
        post("friends-review", Privacy.FRIENDS, true, false);

        assertThat(canComment("friends-review", AUTHOR)).isTrue();
        assertThat(canComment("friends-review", FRIEND)).isTrue();
        for (String outsider : new String[]{FOLLOWER, STRANGER, BLOCKED, ""}) {
            assertThat(canComment("friends-review", outsider)).as(outsider).isFalse();
            assertThat(canRead("friends-review", outsider)).as(outsider).isFalse();
        }
        assertThat(canRead("friends-review", FRIEND)).isTrue();
    }

    @Test
    void publicPlacePost_followerAndStrangerMayComment_blockedMayNot() {
        post("public-share", Privacy.PUBLIC, true, false);

        assertThat(canComment("public-share", FOLLOWER)).isTrue();
        assertThat(canComment("public-share", STRANGER)).isTrue();
        assertThat(canComment("public-share", BLOCKED)).isFalse();
        assertThat(canRead("public-share", BLOCKED)).isFalse();
    }

    @Test
    void guest_mayReadPublicHistoryButHasNoInteractionIdentity() {
        post("public-share", Privacy.PUBLIC, true, false);

        assertThat(canRead("public-share", "")).isTrue();
        verify(relationships, never()).get(any(), any());
    }

    @Test
    void permanentlyClosedPlace_keepsHistoryReadableButRejectsNewComments() {
        post("closed", Privacy.FRIENDS, true, true);

        assertThat(canRead("closed", AUTHOR)).isTrue();
        assertThat(canRead("closed", FRIEND)).isTrue();
        assertThat(canRead("closed", STRANGER)).isFalse();

        ContentAccessResponse authorAccess = service.commentAccess("closed", AUTHOR);
        assertThat(authorAccess.accessible()).isFalse();
        assertThat(authorAccess.denialCode()).isEqualTo(ContentAccessResponse.DENIAL_PLACE_CLOSED);

        ContentAccessResponse friendAccess = service.commentAccess("closed", FRIEND);
        assertThat(friendAccess.accessible()).isFalse();
        assertThat(friendAccess.denialCode()).isEqualTo(ContentAccessResponse.DENIAL_PLACE_CLOSED);

        // Unauthorized viewers receive exists=false with null ownerId/denialCode (no existence leak, single-RPC 404).
        ContentAccessResponse strangerAccess = service.commentAccess("closed", STRANGER);
        assertThat(strangerAccess.exists()).isFalse();
        assertThat(strangerAccess.accessible()).isFalse();
        assertThat(strangerAccess.ownerId()).isNull();
        assertThat(strangerAccess.denialCode()).isNull();
    }

    @Test
    void legacyPost_blockStopsNewInteractionsButKeepsReadBehaviour() {
        post("legacy", Privacy.PUBLIC, false, false);

        assertThat(canComment("legacy", STRANGER)).isTrue();
        assertThat(canComment("legacy", BLOCKED)).isFalse();
        assertThat(canRead("legacy", BLOCKED)).isTrue();
    }

    @Test
    void author_neverNeedsARelationshipLookup() {
        post("legacy", Privacy.PRIVATE, false, false);

        assertThat(canComment("legacy", AUTHOR)).isTrue();
        verify(relationships, never()).get(any(), any());
    }

    @Test
    void unknownRelationship_failsClosedForNewInteractions() {
        post("legacy", Privacy.PUBLIC, false, false);
        when(relationships.get(AUTHOR, "unknown")).thenReturn(null);

        assertThat(canComment("legacy", "unknown")).isFalse();
    }

    @Test
    void readAccessNeverReturnsTheOwnerId() {
        post("review", Privacy.PUBLIC, true, false);

        ContentAccessResponse read = service.commentReadAccess("review", FRIEND);
        assertThat(read.accessible()).isTrue();
        assertThat(read.ownerId()).isNull();
    }

    @Test
    void missingPost_isReportedAsMissingForBothChecks() {
        when(posts.findById("missing")).thenReturn(Optional.empty());

        assertThat(service.commentAccess("missing", FRIEND).exists()).isFalse();
        assertThat(service.commentReadAccess("missing", FRIEND).exists()).isFalse();
    }
}
