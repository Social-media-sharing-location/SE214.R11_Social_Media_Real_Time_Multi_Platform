package com.socialapp.media.service;
import com.socialapp.media.storage.*;
import com.socialapp.media.repository.MediaFileRepository;
import com.socialapp.media.entity.*;
import com.socialapp.media.privatecontent.ChatMediaAccessClient;
import com.socialapp.media.privatecontent.PostMediaAccessClient;
import com.socialapp.media.controller.MediaController;
import com.socialapp.common.security.CurrentUserContext;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import java.io.ByteArrayInputStream;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
class PrivateMediaTest {
    private static final byte[] PNG_BYTES = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01};
    ObjectStorageClient storage;MediaFileRepository repository;PostMediaAccessClient access;ChatMediaAccessClient chatAccess;MediaService service;
    @BeforeEach void setup(){
        storage=mock(ObjectStorageClient.class);repository=mock(MediaFileRepository.class);
        access=mock(PostMediaAccessClient.class);chatAccess=mock(ChatMediaAccessClient.class);
        service=new MediaService(storage,repository,access,chatAccess);
        ReflectionTestUtils.setField(service,"bucket","public-bucket");
        ReflectionTestUtils.setField(service,"privateBucket","post-private");
        ReflectionTestUtils.setField(service,"publicEndpoint","http://storage.test");
    }
    @AfterEach void cleanup(){CurrentUserContext.clearForTests();}
    MediaFile file(){return MediaFile.builder().id("media-1").ownerId("alice").purpose(MediaPurpose.POST)
        .url("/api/media/media-1/content/media.png").storageBucket("post-private").objectKey("POST/key").contentType("image/png").sizeBytes(3).build();}
    MediaFile chatFile(){return MediaFile.builder().id("chat-media-1").ownerId("alice").purpose(MediaPurpose.CHAT)
        .url("/api/media/chat-media-1/content/media.png").storageBucket("post-private").objectKey("CHAT/chat-media-1.png").contentType("image/png").sizeBytes(3).build();}
    @Test void postUploadUsesPrivateBucketAndDoesNotExposeStorageUrl() throws Exception {
        when(repository.save(any())).thenAnswer(i->i.getArgument(0));
        var response=service.upload("alice",new MockMultipartFile("file","image.png","image/png",PNG_BYTES),"POST");
        assertThat(response.url()).startsWith("/api/media/").endsWith("/content/media.png").doesNotContain("storage.test","alice","image");
        var captured=org.mockito.ArgumentCaptor.forClass(MediaFile.class);verify(repository).save(captured.capture());
        assertThat(captured.getValue().getStorageBucket()).isEqualTo("post-private");
    }
    @Test void rejectsUnconfiguredPrivateBucketInsteadOfFallingBackToPublic() {
        ReflectionTestUtils.setField(service,"privateBucket","");
        assertThatThrownBy(()->service.upload("alice",new MockMultipartFile("file","x.png","image/png",PNG_BYTES),"POST"))
            .isInstanceOf(com.socialapp.common.exception.ApiException.class);
        assertThatThrownBy(()->service.upload("alice",new MockMultipartFile("file","x.png","image/png",PNG_BYTES),"CHAT"))
            .isInstanceOf(com.socialapp.common.exception.ApiException.class);
        verifyNoInteractions(storage,repository);
    }
    @Test void deniesStrangerAnonymousAndReusedUrlWithoutReadingBytes() throws Exception {
        when(repository.findById("media-1")).thenReturn(Optional.of(file()));
        assertThatThrownBy(()->service.content("media-1","bob")).isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);
        assertThatThrownBy(()->service.content("media-1",null)).isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);
        verifyNoInteractions(storage);
    }
    @Test void authorizedFriendReadsButSameUrlStopsWorkingWhenPostAccessChanges() throws Exception {
        var file=file();when(repository.findById(file.getId())).thenReturn(Optional.of(file));
        when(access.canRead(file.getUrl(),"alice","friend")).thenReturn(true,false);
        when(storage.getObject("post-private","POST/key")).thenReturn(new ByteArrayInputStream(new byte[]{1,2,3}));
        assertThat(service.content(file.getId(),"friend").stream().readAllBytes()).containsExactly(1,2,3);
        assertThatThrownBy(()->service.content(file.getId(),"friend")).isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);
    }
    @Test void ownerCanPreviewBeforePostAndResponsesAreNeverCacheable() throws Exception {
        when(repository.findById("media-1")).thenReturn(Optional.of(file()));
        when(storage.getObject("post-private","POST/key")).thenAnswer(i->new ByteArrayInputStream(new byte[]{1,2,3}));
        CurrentUserContext.setForTests("alice",List.of("USER"));
        var response=new MediaController(service).content("media-1");
        assertThat(response.getHeaders().getCacheControl()).contains("no-store","private");
        assertThat(response.getHeaders().getFirst("Vary")).isEqualTo("Authorization");
        assertThat(response.getBody().getInputStream().readAllBytes()).containsExactly(1,2,3);
        verifyNoInteractions(access);
    }
    @Test void failsClosedWhenPostServiceCannotVerifyCurrentRights() {
        when(repository.findById("media-1")).thenReturn(Optional.of(file()));
        when(access.canRead(anyString(),anyString(),anyString())).thenThrow(new IllegalStateException("down"));
        assertThatThrownBy(()->service.content("media-1","friend")).isInstanceOf(com.socialapp.common.exception.ApiException.class);
        verifyNoInteractions(storage);
    }
    @Test void reusedUrlFromAnotherSessionGetsTheSameAnswerAsMissingMedia() {
        var file=file();when(repository.findById("media-1")).thenReturn(Optional.of(file));
        when(repository.findById("missing")).thenReturn(Optional.empty());
        when(access.canRead(file.getUrl(),"alice","stranger")).thenReturn(false);
        String denied=catchThrowable(()->service.content("media-1","stranger")).getMessage();
        assertThat(catchThrowable(()->service.content("missing","stranger")))
            .isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class).hasMessage(denied);
        CurrentUserContext.setForTests("stranger",List.of("USER"));
        assertThat(catchThrowable(()->service.get("media-1"))).hasMessage(denied);
        assertThat(catchThrowable(()->service.get("missing"))).hasMessage(denied);
        assertThat(denied).doesNotContain("media-1","missing");
        var publicFile=file();publicFile.setPurpose(MediaPurpose.AVATAR);publicFile.setStorageBucket(null);
        when(repository.findById("avatar")).thenReturn(Optional.of(publicFile));
        assertThat(catchThrowable(()->service.content("avatar","stranger"))).hasMessage(denied);
        verifyNoInteractions(storage);
    }
    @Test void friendSeesMediaMetadataWithoutUploaderIdWhileOwnerKeepsIt() {
        var file=file();when(repository.findById("media-1")).thenReturn(Optional.of(file));
        when(access.canRead(file.getUrl(),"alice","friend")).thenReturn(true);
        CurrentUserContext.setForTests("friend",List.of("USER"));
        var seen=service.get("media-1");
        assertThat(seen.ownerId()).isNull();
        assertThat(seen.url()).isEqualTo(file.getUrl()).doesNotContain("alice");
        CurrentUserContext.setForTests("alice",List.of("USER"));
        assertThat(service.get("media-1").ownerId()).isEqualTo("alice");
        var response=new MediaController(service).get("media-1");
        assertThat(response.getHeaders().getCacheControl()).contains("no-store","private");
        assertThat(response.getHeaders().getFirst("Vary")).isEqualTo("Authorization");
    }
    @Test void bytesResponseNamesNoFileAndSendsNoReferrer() throws Exception {
        when(repository.findById("media-1")).thenReturn(Optional.of(file()));
        when(storage.getObject("post-private","POST/key")).thenAnswer(i->new ByteArrayInputStream(new byte[]{1,2,3}));
        CurrentUserContext.setForTests("alice",List.of("USER"));
        var headers=new MediaController(service).content("media-1").getHeaders();
        assertThat(headers.getFirst("Content-Disposition")).isEqualTo("inline");
        assertThat(headers.getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(headers.toSingleValueMap().values()).noneMatch(value->value.contains("alice"));
    }
    @Test void internalMetadataRemainsUsableWithoutGrantingByteAccess() {
        when(repository.findById("media-1")).thenReturn(Optional.of(file()));
        assertThat(service.get("media-1").url()).startsWith("/api/media/");
        assertThatThrownBy(()->service.content("media-1",null)).isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);
        CurrentUserContext.setForTests("stranger",List.of("USER"));
        assertThatThrownBy(()->service.get("media-1")).isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);
        verifyNoInteractions(storage);
    }

    @Test void guestReadsVisiblePlaceCoverImageWhileDeniedPrivatePostMedia() throws Exception {
        var cover = file();
        when(repository.findById("media-1")).thenReturn(Optional.of(cover));
        when(access.canRead(cover.getUrl(), "alice", "")).thenReturn(true);
        when(storage.getObject("post-private", "POST/key")).thenAnswer(i -> new ByteArrayInputStream(new byte[]{7, 8, 9}));

        var response = new MediaController(service).content("media-1");
        assertThat(response.getBody().getInputStream().readAllBytes()).containsExactly(7, 8, 9);

        when(access.canRead(cover.getUrl(), "alice", "")).thenReturn(false);
        assertThatThrownBy(() -> service.content("media-1", null))
                .isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);
    }

    @Test void chatMediaAllowsOwnerAndConversationMemberWhileDenyingStrangerGuestAndErrors() throws Exception {
        var chat = chatFile();
        when(repository.findById(chat.getId())).thenReturn(Optional.of(chat));
        when(storage.getObject("post-private", "CHAT/chat-media-1.png"))
                .thenAnswer(i -> new ByteArrayInputStream(new byte[]{4, 5, 6}));

        // Owner allowed immediately without calling chat-service.
        CurrentUserContext.setForTests("alice", List.of("USER"));
        assertThat(service.content(chat.getId(), "alice").stream().readAllBytes()).containsExactly(4, 5, 6);
        assertThat(service.get(chat.getId()).ownerId()).isEqualTo("alice");
        verifyNoInteractions(chatAccess, access);

        // Authorized conversation member allowed; metadata hides ownerId.
        when(chatAccess.checkAccess(chat.getId(), "bob")).thenReturn(Map.of("allowed", true));
        CurrentUserContext.setForTests("bob", List.of("USER"));
        assertThat(service.content(chat.getId(), "bob").stream().readAllBytes()).containsExactly(4, 5, 6);
        assertThat(service.get(chat.getId()).ownerId()).isNull();

        // Non-member denied with 404.
        when(chatAccess.checkAccess(chat.getId(), "stranger")).thenReturn(Map.of("allowed", false));
        CurrentUserContext.setForTests("stranger", List.of("USER"));
        assertThatThrownBy(() -> service.content(chat.getId(), "stranger"))
                .isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.get(chat.getId()))
                .isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);

        // Anonymous guest denied with 404 without calling chat-service.
        CurrentUserContext.clearForTests();
        assertThatThrownBy(() -> service.content(chat.getId(), null))
                .isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);

        // Chat service error fails closed with 404.
        when(chatAccess.checkAccess(chat.getId(), "bob")).thenThrow(new IllegalStateException("chat-service down"));
        CurrentUserContext.setForTests("bob", List.of("USER"));
        assertThatThrownBy(() -> service.content(chat.getId(), "bob"))
                .isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.get(chat.getId()))
                .isInstanceOf(com.socialapp.common.exception.ResourceNotFoundException.class);
    }

}
