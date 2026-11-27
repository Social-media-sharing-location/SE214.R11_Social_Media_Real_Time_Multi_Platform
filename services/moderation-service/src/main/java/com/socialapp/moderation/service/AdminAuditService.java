package com.socialapp.moderation.service;

import com.socialapp.common.event.AdminAuditEvent;
import com.socialapp.moderation.entity.AdminAuditLog;
import com.socialapp.moderation.repository.AdminAuditLogRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.UUID;

/** Writes and reads admin_audit_logs. Callers check admin rights; this class only stores. */
@Slf4j
@Service
public class AdminAuditService {

    static final int MAX_REASON_LENGTH = 500;
    static final int MAX_DETAIL_LENGTH = 255;
    static final int MAX_PAGE_SIZE = 100;
    static final String SOURCE = "moderation-service";

    private final AdminAuditLogRepository repository;
    private final TransactionTemplate writeTx;
    private final TransactionTemplate readTx;

    @Autowired
    public AdminAuditService(AdminAuditLogRepository repository, PlatformTransactionManager transactionManager) {
        this.repository = repository;
        if (transactionManager != null) {
            TransactionTemplate write = new TransactionTemplate(transactionManager);
            write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.writeTx = write;

            TransactionTemplate read = new TransactionTemplate(transactionManager);
            read.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            read.setReadOnly(true);
            this.readTx = read;
        } else {
            this.writeTx = null;
            this.readTx = null;
        }
    }

    AdminAuditService(AdminAuditLogRepository repository) {
        this(repository, null);
    }

    /**
     * Records an action taken in this service. Runs in its own transaction so a
     * FAILED/DENIED outcome is kept even when the caller's transaction rolls back.
     */
    public void recordLocal(String actorId, String action, String targetType, String targetId,
                            String outcome, String reason, String detail) {
        store(new AdminAuditEvent(UUID.randomUUID().toString(), actorId, action, targetType, targetId,
                outcome, reason, detail, SOURCE, Instant.now()));
    }

    /** Stores an audit event in an isolated transaction; a redelivered event id is ignored. */
    public void store(AdminAuditEvent event) {
        if (event == null || isBlank(event.eventId()) || isBlank(event.action())
                || isBlank(event.targetType()) || isBlank(event.targetId()) || isBlank(event.outcome())) {
            log.warn("Ignoring incomplete admin audit event");
            return;
        }
        AdminAuditLog entry = AdminAuditLog.builder()
                .id(event.eventId())
                .actorId(isBlank(event.actorId()) ? "anonymous" : event.actorId())
                .action(event.action())
                .targetType(event.targetType())
                .targetId(event.targetId())
                .outcome(event.outcome())
                .reason(truncate(event.reason(), MAX_REASON_LENGTH))
                .detail(truncate(event.detail(), MAX_DETAIL_LENGTH))
                .sourceService(isBlank(event.sourceService()) ? "unknown" : event.sourceService())
                .occurredAt(event.occurredAt() == null ? Instant.now() : event.occurredAt())
                .build();
        try {
            if (writeTx != null) {
                writeTx.executeWithoutResult(status -> insertIfAbsent(entry));
            } else {
                insertIfAbsent(entry);
            }
        } catch (DataIntegrityViolationException ex) {
            if (existsSafely(event.eventId())) {
                // Two consumers raced on the same redelivered event: the first insert wins.
                log.debug("Admin audit event {} already stored", event.eventId());
                return;
            }
            log.error("Failed to store admin audit event {} ({}): {}",
                    event.eventId(), event.action(), ex.getClass().getSimpleName());
        }
    }

    private void insertIfAbsent(AdminAuditLog entry) {
        if (repository.existsById(entry.getId())) {
            return;
        }
        repository.saveAndFlush(entry);
    }

    private boolean existsSafely(String eventId) {
        try {
            return readTx != null
                    ? Boolean.TRUE.equals(readTx.execute(status -> repository.existsById(eventId)))
                    : repository.existsById(eventId);
        } catch (RuntimeException lookupEx) {
            log.error("Failed to verify duplicate state for admin audit event {}: {}",
                    eventId, lookupEx.getClass().getSimpleName());
            return false;
        }
    }

    @Transactional(readOnly = true)
    public Page<AdminAuditLog> search(String actorId, String targetType, String targetId, String action,
                                      Pageable pageable) {
        Pageable bounded = pageable == null || pageable.isUnpaged()
                ? PageRequest.of(0, 20)
                : PageRequest.of(Math.max(0, pageable.getPageNumber()),
                        Math.max(1, Math.min(pageable.getPageSize(), MAX_PAGE_SIZE)));
        return repository.search(blankToNull(actorId), blankToNull(targetType), blankToNull(targetId),
                blankToNull(action), bounded);
    }

    static String truncate(String value) {
        return truncate(value, MAX_REASON_LENGTH);
    }

    static String truncate(String value, int maxLength) {
        if (value == null) return null;
        String trimmed = value.strip();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value.strip();
    }
}
