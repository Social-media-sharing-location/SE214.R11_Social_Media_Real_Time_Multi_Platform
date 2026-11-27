package com.socialapp.fanpage.service;

import com.socialapp.fanpage.entity.AdminRole;
import com.socialapp.fanpage.entity.Fanpage;
import com.socialapp.fanpage.repository.FanpageRepository;
import com.socialapp.fanpage.repository.PageAdminRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Authorization and delivery-target lookups for Official Fanpage messaging (SE214-44).
 * A Fanpage is eligible only while verified for an official Place, and only current
 * OWNER/ADMIN/EDITOR managers may speak or receive replies on its behalf.
 */
@Service
@RequiredArgsConstructor
public class FanpageChatAccessService {

    private static final Set<AdminRole> MANAGERS =
            EnumSet.of(AdminRole.OWNER, AdminRole.ADMIN, AdminRole.EDITOR);

    private final FanpageRepository fanpageRepository;
    private final PageAdminRepository pageAdminRepository;
    private final EntityManager entityManager;

    public record ChatAccess(boolean official, boolean manager) {
    }

    public ChatAccess chatAccess(String fanpageId, String userId) {
        boolean official = isOfficial(fanpageId);
        boolean manager = official
                && userId != null
                && !userId.isBlank()
                && pageAdminRepository.findByPageIdAndUserId(fanpageId, userId)
                        .map(admin -> MANAGERS.contains(admin.getRole()))
                        .orElse(false);
        return new ChatAccess(official, manager);
    }

    public List<String> chatManagers(String fanpageId) {
        if (!isOfficial(fanpageId)) {
            return List.of();
        }
        return entityManager.createQuery(
                        "SELECT DISTINCT a.userId FROM PageAdmin a WHERE a.pageId = :pageId AND a.role IN :roles",
                        String.class)
                .setParameter("pageId", fanpageId)
                .setParameter("roles", MANAGERS)
                .getResultList();
    }

    private boolean isOfficial(String fanpageId) {
        if (fanpageId == null || fanpageId.isBlank()) {
            return false;
        }
        return fanpageRepository.findById(fanpageId)
                .map(FanpageChatAccessService::isOfficialPage)
                .orElse(false);
    }

    private static boolean isOfficialPage(Fanpage page) {
        return page.isVerified()
                && page.getOfficialPlaceId() != null
                && !page.getOfficialPlaceId().isBlank();
    }
}
