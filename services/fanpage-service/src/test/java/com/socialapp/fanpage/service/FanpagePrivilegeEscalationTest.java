package com.socialapp.fanpage.service;

import com.socialapp.common.exception.BadRequestException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.fanpage.dto.AddAdminRequest;
import com.socialapp.fanpage.entity.AdminRole;
import com.socialapp.fanpage.entity.Fanpage;
import com.socialapp.fanpage.entity.PageAdmin;
import com.socialapp.fanpage.repository.FanpageRepository;
import com.socialapp.fanpage.repository.PageAdminRepository;
import com.socialapp.fanpage.repository.PageFollowerRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AT-31 & F03 tests: Chặn owner privilege escalation.
 * Người có quyền Fanpage không được tự nâng quyền sở hữu hoặc sửa quyền ngoài chính sách.
 */
@ExtendWith(MockitoExtension.class)
class FanpagePrivilegeEscalationTest {

    @Mock
    private FanpageRepository fanpageRepository;
    @Mock
    private PageFollowerRepository pageFollowerRepository;
    @Mock
    private PageAdminRepository pageAdminRepository;

    private KafkaTemplate<String, Object> kafkaTemplate;
    private FanpageService fanpageService;

    @BeforeEach
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        fanpageService = new FanpageService(fanpageRepository, pageFollowerRepository, pageAdminRepository, kafkaTemplate);
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    private Fanpage samplePage() {
        return Fanpage.builder()
                .id("page-1")
                .name("Test Brand Page")
                .ownerId("owner-user")
                .build();
    }

    private PageAdmin adminRow(String userId, AdminRole role) {
        return PageAdmin.builder()
                .id("row-" + userId)
                .pageId("page-1")
                .userId(userId)
                .role(role)
                .build();
    }

    // ==========================================
    // AT-31: Admin thường không thể tự nâng lên OWNER
    // ==========================================

    @Test
    void adminAttemptsToPromoteSelfToOwner_throwsForbidden_AT31() {
        CurrentUserContext.setForTests("regular-admin", List.of("USER"));

        when(pageAdminRepository.findByPageIdAndUserId("page-1", "regular-admin"))
                .thenReturn(Optional.of(adminRow("regular-admin", AdminRole.ADMIN)));

        // AT-31: Admin gọi API tự đổi vai trò thành OWNER -> Từ chối 403; Owner không đổi
        assertThatThrownBy(() -> fanpageService.addOrUpdateAdmin(
                "page-1", new AddAdminRequest("regular-admin", AdminRole.OWNER)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("Only page owner may perform this action");

        verify(pageAdminRepository, never()).save(any());
    }

    @Test
    void adminAttemptsToAssignOwnerToOthers_throwsForbidden_F03() {
        CurrentUserContext.setForTests("regular-admin", List.of("USER"));

        when(pageAdminRepository.findByPageIdAndUserId("page-1", "regular-admin"))
                .thenReturn(Optional.of(adminRow("regular-admin", AdminRole.ADMIN)));

        // Admin thường không thể gán OWNER cho người khác
        assertThatThrownBy(() -> fanpageService.addOrUpdateAdmin(
                "page-1", new AddAdminRequest("other-user", AdminRole.OWNER)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("Only page owner may perform this action");

        verify(pageAdminRepository, never()).save(any());
    }

    @Test
    void adminAttemptsToAddRegularAdmin_throwsForbidden() {
        CurrentUserContext.setForTests("regular-admin", List.of("USER"));

        when(pageAdminRepository.findByPageIdAndUserId("page-1", "regular-admin"))
                .thenReturn(Optional.of(adminRow("regular-admin", AdminRole.ADMIN)));

        // Admin thường không thể thêm admin khác (chỉ Owner mới có quyền)
        assertThatThrownBy(() -> fanpageService.addOrUpdateAdmin(
                "page-1", new AddAdminRequest("new-user", AdminRole.ADMIN)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("Only page owner may perform this action");

        verify(pageAdminRepository, never()).save(any());
    }

    @Test
    void ownerAttemptsToAssignOwnerViaAddAdmin_throwsForbidden() {
        CurrentUserContext.setForTests("owner-user", List.of("USER"));

        when(pageAdminRepository.findByPageIdAndUserId("page-1", "owner-user"))
                .thenReturn(Optional.of(adminRow("owner-user", AdminRole.OWNER)));
        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(samplePage()));

        // Chuyển nhượng Owner không được qua endpoint admin thông thường
        assertThatThrownBy(() -> fanpageService.addOrUpdateAdmin(
                "page-1", new AddAdminRequest("target-user", AdminRole.OWNER)))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("Cannot assign OWNER role via regular admin management");

        verify(pageAdminRepository, never()).save(any());
    }

    @Test
    void adminAttemptsToRemoveAdmin_throwsForbidden() {
        CurrentUserContext.setForTests("regular-admin", List.of("USER"));

        when(pageAdminRepository.findByPageIdAndUserId("page-1", "regular-admin"))
                .thenReturn(Optional.of(adminRow("regular-admin", AdminRole.ADMIN)));

        // Admin thường không được gỡ admin
        assertThatThrownBy(() -> fanpageService.removeAdmin("page-1", "target-user"))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("Only page owner may perform this action");

        verify(pageAdminRepository, never()).delete(any());
    }

    @Test
    void ownerAttemptsToRemoveSelfAsOwner_throwsBadRequest() {
        CurrentUserContext.setForTests("owner-user", List.of("USER"));

        when(pageAdminRepository.findByPageIdAndUserId("page-1", "owner-user"))
                .thenReturn(Optional.of(adminRow("owner-user", AdminRole.OWNER)));

        // Cấm gỡ owner qua removeAdmin
        assertThatThrownBy(() -> fanpageService.removeAdmin("page-1", "owner-user"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Cannot remove page owner");

        verify(pageAdminRepository, never()).delete(any());
    }

    // ==========================================
    // Owner hợp lệ thêm ADMIN hoặc EDITOR
    // ==========================================

    @Test
    void ownerAddsAdmin_success() {
        CurrentUserContext.setForTests("owner-user", List.of("USER"));

        when(pageAdminRepository.findByPageIdAndUserId("page-1", "owner-user"))
                .thenReturn(Optional.of(adminRow("owner-user", AdminRole.OWNER)));
        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(samplePage()));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "new-admin"))
                .thenReturn(Optional.empty());
        when(pageAdminRepository.save(any(PageAdmin.class))).thenAnswer(inv -> inv.getArgument(0));

        PageAdmin result = fanpageService.addOrUpdateAdmin(
                "page-1", new AddAdminRequest("new-admin", AdminRole.ADMIN));

        assertThat(result.getUserId()).isEqualTo("new-admin");
        assertThat(result.getRole()).isEqualTo(AdminRole.ADMIN);
        verify(pageAdminRepository).save(any(PageAdmin.class));
    }

    @Test
    void ownerAddsEditor_success() {
        CurrentUserContext.setForTests("owner-user", List.of("USER"));

        when(pageAdminRepository.findByPageIdAndUserId("page-1", "owner-user"))
                .thenReturn(Optional.of(adminRow("owner-user", AdminRole.OWNER)));
        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(samplePage()));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "new-editor"))
                .thenReturn(Optional.empty());
        when(pageAdminRepository.save(any(PageAdmin.class))).thenAnswer(inv -> inv.getArgument(0));

        PageAdmin result = fanpageService.addOrUpdateAdmin(
                "page-1", new AddAdminRequest("new-editor", AdminRole.EDITOR));

        assertThat(result.getUserId()).isEqualTo("new-editor");
        assertThat(result.getRole()).isEqualTo(AdminRole.EDITOR);
        verify(pageAdminRepository).save(any(PageAdmin.class));
    }

    @Test
    void ownerAttemptsToDemoteOwnerRowViaAddAdmin_throwsForbidden() {
        CurrentUserContext.setForTests("owner-user", List.of("USER"));

        when(pageAdminRepository.findByPageIdAndUserId("page-1", "owner-user"))
                .thenReturn(Optional.of(adminRow("owner-user", AdminRole.OWNER)));
        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(samplePage()));

        assertThatThrownBy(() -> fanpageService.addOrUpdateAdmin(
                "page-1", new AddAdminRequest("owner-user", AdminRole.EDITOR)))
                .isInstanceOf(ForbiddenException.class)
                .extracting("code").isEqualTo("OWNER_MODIFICATION_FORBIDDEN");

        verify(pageAdminRepository, never()).save(any());
    }

    @Test
    void nonOwnerManagerCanLeaveSelf_whileStrangerCannot() {
        CurrentUserContext.setForTests("editor-user", List.of("USER"));
        PageAdmin editor = adminRow("editor-user", AdminRole.EDITOR);
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "editor-user"))
                .thenReturn(Optional.of(editor));

        fanpageService.removeAdmin("page-1", "editor-user");
        verify(pageAdminRepository).delete(editor);

        CurrentUserContext.setForTests("stranger-user", List.of("USER"));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "stranger-user"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> fanpageService.removeAdmin("page-1", "stranger-user"))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void transferOwnership_onlyPlatformAdminAllowed_andUpdatesOwnerAtomically() {
        CurrentUserContext.setForTests("owner-user", List.of("USER"));
        assertThatThrownBy(() -> fanpageService.transferOwnership(
                "page-1",
                new com.socialapp.fanpage.dto.TransferOwnerRequest("admin-user", AdminRole.ADMIN, "handover")))
                .isInstanceOf(ForbiddenException.class)
                .extracting("code").isEqualTo("PERMISSION_DENIED");
        verify(fanpageRepository, never()).save(any());

        CurrentUserContext.setForTests("platform-admin", List.of("ROLE_ADMIN"));
        Fanpage page = samplePage();
        PageAdmin oldOwner = adminRow("owner-user", AdminRole.OWNER);
        PageAdmin existingAdmin = adminRow("admin-user", AdminRole.ADMIN);
        when(fanpageRepository.findById("page-1")).thenReturn(Optional.of(page));
        when(pageAdminRepository.findByPageIdAndRole("page-1", AdminRole.OWNER)).thenReturn(List.of(oldOwner));
        when(pageAdminRepository.findByPageIdAndUserId("page-1", "admin-user")).thenReturn(Optional.of(existingAdmin));
        when(pageAdminRepository.save(any(PageAdmin.class))).thenAnswer(inv -> inv.getArgument(0));
        when(fanpageRepository.save(any(Fanpage.class))).thenAnswer(inv -> inv.getArgument(0));

        var res = fanpageService.transferOwnership(
                "page-1",
                new com.socialapp.fanpage.dto.TransferOwnerRequest("admin-user", AdminRole.ADMIN, "handover"));

        assertThat(res.previousOwnerId()).isEqualTo("owner-user");
        assertThat(res.newOwnerId()).isEqualTo("admin-user");
        assertThat(res.previousOwnerNewRole()).isEqualTo(AdminRole.ADMIN);
        assertThat(oldOwner.getRole()).isEqualTo(AdminRole.ADMIN);
        assertThat(existingAdmin.getRole()).isEqualTo(AdminRole.OWNER);
        assertThat(page.getOwnerId()).isEqualTo("admin-user");
    }
}
