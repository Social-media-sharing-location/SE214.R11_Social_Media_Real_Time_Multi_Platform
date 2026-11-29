package com.socialapp.fanpage.service;

import com.socialapp.fanpage.entity.AdminRole;
import com.socialapp.fanpage.entity.Fanpage;
import com.socialapp.fanpage.entity.PageAdmin;
import com.socialapp.fanpage.repository.FanpageRepository;
import com.socialapp.fanpage.repository.PageAdminRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FanpageChatAccessServiceTest {

    private FanpageRepository fanpageRepository;
    private PageAdminRepository pageAdminRepository;
    private EntityManager entityManager;
    private FanpageChatAccessService service;

    @BeforeEach
    void setUp() {
        fanpageRepository = mock(FanpageRepository.class);
        pageAdminRepository = mock(PageAdminRepository.class);
        entityManager = mock(EntityManager.class);
        service = new FanpageChatAccessService(fanpageRepository, pageAdminRepository, entityManager);
    }

    @Test
    void chatAccessRequiresOfficialVerifiedFanpageAndCurrentManagerRole() {
        when(fanpageRepository.findById("page-a")).thenReturn(Optional.of(page("page-a", true, "place-1")));
        when(fanpageRepository.findById("page-unverified")).thenReturn(Optional.of(page("page-unverified", false, null)));
        when(fanpageRepository.findById("missing")).thenReturn(Optional.empty());

        when(pageAdminRepository.findByPageIdAndUserId("page-a", "owner-a"))
                .thenReturn(Optional.of(admin("page-a", "owner-a", AdminRole.OWNER)));
        when(pageAdminRepository.findByPageIdAndUserId("page-a", "admin-a"))
                .thenReturn(Optional.of(admin("page-a", "admin-a", AdminRole.ADMIN)));
        when(pageAdminRepository.findByPageIdAndUserId("page-a", "editor-a"))
                .thenReturn(Optional.of(admin("page-a", "editor-a", AdminRole.EDITOR)));
        when(pageAdminRepository.findByPageIdAndUserId("page-a", "outsider"))
                .thenReturn(Optional.empty());

        assertThat(service.chatAccess("page-a", "owner-a"))
                .isEqualTo(new FanpageChatAccessService.ChatAccess(true, true));
        assertThat(service.chatAccess("page-a", "admin-a"))
                .isEqualTo(new FanpageChatAccessService.ChatAccess(true, true));
        assertThat(service.chatAccess("page-a", "editor-a"))
                .isEqualTo(new FanpageChatAccessService.ChatAccess(true, true));
        assertThat(service.chatAccess("page-a", "outsider"))
                .isEqualTo(new FanpageChatAccessService.ChatAccess(true, false));

        // Unverified or missing Fanpage never allows a chat sender, regardless of role.
        assertThat(service.chatAccess("page-unverified", "owner-a"))
                .isEqualTo(new FanpageChatAccessService.ChatAccess(false, false));
        assertThat(service.chatAccess("missing", "owner-a"))
                .isEqualTo(new FanpageChatAccessService.ChatAccess(false, false));
        assertThat(service.chatAccess(" ", "owner-a"))
                .isEqualTo(new FanpageChatAccessService.ChatAccess(false, false));
    }

    @Test
    @SuppressWarnings("unchecked")
    void chatManagersListsCurrentManagersOnlyForOfficialFanpage() {
        when(fanpageRepository.findById("page-a")).thenReturn(Optional.of(page("page-a", true, "place-1")));
        when(fanpageRepository.findById("page-unverified")).thenReturn(Optional.of(page("page-unverified", false, null)));

        TypedQuery<String> query = mock(TypedQuery.class);
        when(entityManager.createQuery(anyString(), eq(String.class))).thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(List.of("owner-a", "editor-a"));

        assertThat(service.chatManagers("page-a")).containsExactly("owner-a", "editor-a");
        assertThat(service.chatManagers("page-unverified")).isEmpty();
        assertThat(service.chatManagers("")).isEmpty();
        verify(entityManager, timesOnce()).createQuery(anyString(), eq(String.class));
        verify(pageAdminRepository, never()).findByPageIdAndUserId(anyString(), anyString());
    }

    private static org.mockito.verification.VerificationMode timesOnce() {
        return org.mockito.Mockito.times(1);
    }

    private static Fanpage page(String id, boolean verified, String officialPlaceId) {
        return Fanpage.builder()
                .id(id)
                .name("Cafe A")
                .ownerId("owner-a")
                .verified(verified)
                .officialPlaceId(officialPlaceId)
                .build();
    }

    private static PageAdmin admin(String pageId, String userId, AdminRole role) {
        return PageAdmin.builder().pageId(pageId).userId(userId).role(role).build();
    }
}
