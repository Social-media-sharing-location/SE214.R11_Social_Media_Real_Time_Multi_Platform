package com.socialapp.reaction.service;

import com.socialapp.common.enums.TargetType;
import com.socialapp.common.dto.ContentAccessResponse;
import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ResourceNotFoundException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.reaction.dto.SaveItemRequest;
import com.socialapp.reaction.entity.SavedItem;
import com.socialapp.reaction.repository.SavedItemRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for SavedItemService. The repository is mocked;
 * CurrentUserContext is set/cleared per test via the test-support seam in
 * common-lib rather than a real HTTP request.
 */
@ExtendWith(MockitoExtension.class)
class SavedItemServiceTest {

    @Mock
    private SavedItemRepository savedItemRepository;
    @Mock
    private ReactionTargetAccessService targetAccessService;

    private SavedItemService savedItemService;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        savedItemService = new SavedItemService(savedItemRepository, targetAccessService);
        lenient().when(targetAccessService.requireReadable(any(), anyString(), any()))
                .thenReturn(new ContentAccessResponse(true, true, null));
        lenient().when(targetAccessService.requireInteractive(any(), anyString(), any()))
                .thenReturn(new ContentAccessResponse(true, true, "post-owner-1"));
        lenient().when(targetAccessService.isVisibleForSaved(any(), anyString(), any()))
                .thenReturn(true);
    }

    @AfterEach
    void clearUser() {
        CurrentUserContext.clearForTests();
    }

    private SavedItem existingSavedItem(String id, String userId) {
        return SavedItem.builder()
                .id(id)
                .targetType(TargetType.POST)
                .targetId("post-1")
                .targetOwnerId("post-owner-1")
                .userId(userId)
                .build();
    }

    @Test
    void save_notAlreadySaved_createsNewRow() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        SaveItemRequest request = new SaveItemRequest(TargetType.POST, "post-1", "forged-owner");
        when(savedItemRepository.findByTargetTypeAndTargetIdAndUserId(TargetType.POST, "post-1", "user-1"))
                .thenReturn(Optional.empty());
        when(savedItemRepository.save(any(SavedItem.class))).thenAnswer(inv -> inv.getArgument(0));

        SavedItem saved = savedItemService.save(request);

        assertThat(saved.getUserId()).isEqualTo("user-1");
        assertThat(saved.getTargetId()).isEqualTo("post-1");
        assertThat(saved.getTargetOwnerId()).isEqualTo("post-owner-1");
    }

    @Test
    void save_alreadySaved_returnsExistingRowWithoutInsertingAgain() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        SavedItem existing = existingSavedItem("saved-1", "user-1");
        SaveItemRequest request = new SaveItemRequest(TargetType.POST, "post-1", "post-owner-1");
        when(savedItemRepository.findByTargetTypeAndTargetIdAndUserId(TargetType.POST, "post-1", "user-1"))
                .thenReturn(Optional.of(existing));

        SavedItem saved = savedItemService.save(request);

        assertThat(saved.getId()).isEqualTo("saved-1");
        verify(savedItemRepository, never()).save(any());
    }

    @Test
    void save_missingTargetType_throwsBadRequestAndNeverSaves() {
        SaveItemRequest request = new SaveItemRequest(null, "post-1", "post-owner-1");

        assertThatThrownBy(() -> savedItemService.save(request))
                .isInstanceOf(BadRequestException.class);

        verify(savedItemRepository, never()).save(any());
    }

    @Test
    void save_missingTargetId_throwsBadRequest() {
        SaveItemRequest request = new SaveItemRequest(TargetType.POST, null, "post-owner-1");

        assertThatThrownBy(() -> savedItemService.save(request))
                .isInstanceOf(BadRequestException.class);

        verify(savedItemRepository, never()).save(any());
    }

    @Test
    void unsave_delegatesToRepositoryDeleteForCurrentUser() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));

        savedItemService.unsave(TargetType.POST, "post-1");

        verify(savedItemRepository).deleteByTargetTypeAndTargetIdAndUserId(TargetType.POST, "post-1", "user-1");
    }

    @Test
    void unsave_opensTransactionBeforeDeletingCurrentUsersSavedItem() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .as("derived JPA delete requires an active transaction")
                    .isTrue();
            return null;
        }).when(savedItemRepository).deleteByTargetTypeAndTargetIdAndUserId(
                TargetType.POST, "post-1", "user-1");
        var transactionManager = new AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() { return new Object(); }

            @Override
            protected void doBegin(Object transaction, TransactionDefinition definition) { }

            @Override
            protected void doCommit(DefaultTransactionStatus status) { }

            @Override
            protected void doRollback(DefaultTransactionStatus status) { }
        };
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(transactionManager);
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxyFactory = new ProxyFactory(savedItemService);
        proxyFactory.addAdvice(advice);
        SavedItemService transactionalService = (SavedItemService) proxyFactory.getProxy();

        transactionalService.unsave(TargetType.POST, "post-1");

        verify(savedItemRepository).deleteByTargetTypeAndTargetIdAndUserId(
                TargetType.POST, "post-1", "user-1");
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @Test
    void getMine_present_returnsIt() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        SavedItem existing = existingSavedItem("saved-1", "user-1");
        when(savedItemRepository.findByTargetTypeAndTargetIdAndUserId(TargetType.POST, "post-1", "user-1"))
                .thenReturn(Optional.of(existing));

        Optional<SavedItem> result = savedItemService.getMine(TargetType.POST, "post-1");

        assertThat(result).isPresent();
        assertThat(result.get().getId()).isEqualTo("saved-1");
    }

    @Test
    void getMine_absent_returnsEmpty() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        when(savedItemRepository.findByTargetTypeAndTargetIdAndUserId(TargetType.POST, "post-1", "user-1"))
                .thenReturn(Optional.empty());

        Optional<SavedItem> result = savedItemService.getMine(TargetType.POST, "post-1");

        assertThat(result).isEmpty();
    }

    @Test
    void listMine_delegatesToRepositoryForCurrentUser() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        SavedItem existing = existingSavedItem("saved-1", "user-1");
        Pageable pageable = PageRequest.of(0, 20);
        Page<SavedItem> page = new PageImpl<>(List.of(existing));
        when(savedItemRepository.findByUserIdOrderByCreatedAtDesc("user-1", pageable)).thenReturn(page);

        Page<SavedItem> result = savedItemService.listMine(pageable);

        assertThat(result.getContent()).containsExactly(existing);
    }

    @Test
    void save_onClosedPlace_throwsPlaceClosedWithoutSaving() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        when(targetAccessService.requireInteractive(TargetType.POST, "closed-post-1", "user-1"))
                .thenThrow(new ConflictException(ContentAccessResponse.DENIAL_PLACE_CLOSED,
                        "Place is closed and no longer accepts new interactions"));

        assertThatThrownBy(() -> savedItemService.save(new SaveItemRequest(TargetType.POST, "closed-post-1", null)))
                .isInstanceOfSatisfying(ConflictException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo(ContentAccessResponse.DENIAL_PLACE_CLOSED));

        verify(savedItemRepository, never()).save(any());
    }

    @Test
    void getMine_onClosedPlace_readsHistoryWithoutInteractiveCheck() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        SavedItem existing = existingSavedItem("saved-1", "user-1");
        when(savedItemRepository.findByTargetTypeAndTargetIdAndUserId(TargetType.POST, "closed-post-1", "user-1"))
                .thenReturn(Optional.of(existing));

        Optional<SavedItem> result = savedItemService.getMine(TargetType.POST, "closed-post-1");

        assertThat(result).contains(existing);
        verify(targetAccessService).isVisibleForSaved(TargetType.POST, "closed-post-1", "user-1");
        verify(targetAccessService, never()).requireInteractive(any(), anyString(), any());
    }

    @Test
    void getMine_blockedOrInaccessibleTarget_throwsNotFoundWithoutReadingRepository() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        when(targetAccessService.isVisibleForSaved(TargetType.POST, "blocked-legacy-post", "user-1"))
                .thenReturn(false);

        assertThatThrownBy(() -> savedItemService.getMine(TargetType.POST, "blocked-legacy-post"))
                .isInstanceOf(ResourceNotFoundException.class);

        verify(savedItemRepository, never()).findByTargetTypeAndTargetIdAndUserId(any(), anyString(), anyString());
    }

    @Test
    void listMine_filtersOutUnauthorizedBlockedAndLegacyItemsWithoutLeakingCount() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        SavedItem validPost = SavedItem.builder()
                .id("s-1").targetType(TargetType.POST).targetId("post-valid").targetOwnerId("owner-valid").userId("user-1").build();
        SavedItem unfriendedReview = SavedItem.builder()
                .id("s-2").targetType(TargetType.POST).targetId("friends-review-secret").targetOwnerId("secret-author").userId("user-1").build();
        SavedItem blockedPost = SavedItem.builder()
                .id("s-3").targetType(TargetType.POST).targetId("blocked-post").targetOwnerId("blocked-author").userId("user-1").build();
        SavedItem closedPlacePost = SavedItem.builder()
                .id("s-4").targetType(TargetType.POST).targetId("closed-place-post").targetOwnerId("owner-closed").userId("user-1").build();
        SavedItem legacyReel = SavedItem.builder()
                .id("s-5").targetType(TargetType.REEL).targetId("reel-1").targetOwnerId("owner-reel").userId("user-1").build();

        when(savedItemRepository.findByUserIdOrderByCreatedAtDesc(anyString(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(validPost, unfriendedReview, blockedPost, closedPlacePost, legacyReel),
                        PageRequest.of(0, 50), 5));
        when(targetAccessService.isVisibleForSaved(TargetType.POST, "post-valid", "user-1")).thenReturn(true);
        when(targetAccessService.isVisibleForSaved(TargetType.POST, "friends-review-secret", "user-1")).thenReturn(false);
        when(targetAccessService.isVisibleForSaved(TargetType.POST, "blocked-post", "user-1")).thenReturn(false);
        when(targetAccessService.isVisibleForSaved(TargetType.POST, "closed-place-post", "user-1")).thenReturn(true);
        when(targetAccessService.isVisibleForSaved(TargetType.REEL, "reel-1", "user-1")).thenReturn(false);

        Page<SavedItem> result = savedItemService.listMine(PageRequest.of(0, 20));

        assertThat(result.getContent()).containsExactly(validPost, closedPlacePost);
        assertThat(result.getTotalElements()).isEqualTo(2);
    }

    @Test
    void listMine_scansNextChunkToFillRequestedPageSizeAndSupportsSecondPage() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        SavedItem v1 = SavedItem.builder().id("s-1").targetType(TargetType.POST).targetId("p-1").targetOwnerId("o-1").userId("user-1").build();
        SavedItem hidden = SavedItem.builder().id("s-2").targetType(TargetType.POST).targetId("p-hidden").targetOwnerId("o-h").userId("user-1").build();
        SavedItem v2 = SavedItem.builder().id("s-3").targetType(TargetType.POST).targetId("p-2").targetOwnerId("o-2").userId("user-1").build();
        SavedItem v3 = SavedItem.builder().id("s-4").targetType(TargetType.POST).targetId("p-3").targetOwnerId("o-3").userId("user-1").build();

        when(savedItemRepository.findByUserIdOrderByCreatedAtDesc(anyString(), any(Pageable.class)))
                .thenAnswer(inv -> {
                    Pageable req = inv.getArgument(1);
                    if (req.getPageNumber() == 0) {
                        return new PageImpl<>(List.of(v1, hidden), PageRequest.of(0, req.getPageSize()), 4 + req.getPageSize());
                    }
                    return new PageImpl<>(List.of(v2, v3), PageRequest.of(1, req.getPageSize()), 4);
                });
        when(targetAccessService.isVisibleForSaved(TargetType.POST, "p-1", "user-1")).thenReturn(true);
        when(targetAccessService.isVisibleForSaved(TargetType.POST, "p-hidden", "user-1")).thenReturn(false);
        when(targetAccessService.isVisibleForSaved(TargetType.POST, "p-2", "user-1")).thenReturn(true);
        when(targetAccessService.isVisibleForSaved(TargetType.POST, "p-3", "user-1")).thenReturn(true);

        Page<SavedItem> firstPage = savedItemService.listMine(PageRequest.of(0, 2));
        Page<SavedItem> secondPage = savedItemService.listMine(PageRequest.of(1, 2));

        assertThat(firstPage.getContent()).containsExactly(v1, v2);
        assertThat(firstPage.hasNext()).isTrue();
        assertThat(secondPage.getContent()).containsExactly(v3);
        assertThat(secondPage.hasNext()).isFalse();
    }

    @Test
    void listMine_downstreamAccessFailure_failsClosed() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));
        SavedItem v1 = existingSavedItem("s-1", "user-1");
        when(savedItemRepository.findByUserIdOrderByCreatedAtDesc(anyString(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(v1)));
        when(targetAccessService.isVisibleForSaved(TargetType.POST, "post-1", "user-1"))
                .thenThrow(new IllegalStateException("post-service unavailable"));

        assertThatThrownBy(() -> savedItemService.listMine(PageRequest.of(0, 20)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("post-service unavailable");
    }

    @Test
    void saveUnsaveAndGetMine_rejectNullOrBlankTargetId() {
        CurrentUserContext.setForTests("user-1", List.of("USER"));

        assertThatThrownBy(() -> savedItemService.save(null))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> savedItemService.save(new SaveItemRequest(TargetType.POST, "   ", null)))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> savedItemService.unsave(null, "post-1"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> savedItemService.unsave(TargetType.POST, "  "))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> savedItemService.getMine(null, "post-1"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> savedItemService.getMine(TargetType.POST, ""))
                .isInstanceOf(BadRequestException.class);
    }
}
