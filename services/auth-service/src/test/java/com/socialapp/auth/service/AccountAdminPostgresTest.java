package com.socialapp.auth.service;

import com.socialapp.auth.entity.Account;
import com.socialapp.auth.entity.AccountStatus;
import com.socialapp.auth.entity.RefreshToken;
import com.socialapp.auth.repository.AccountRepository;
import com.socialapp.auth.repository.RefreshTokenRepository;
import com.socialapp.auth.security.RevokedAccountRegistry;
import com.socialapp.common.event.AdminAuditEvent;
import com.socialapp.common.event.KafkaTopics;
import com.socialapp.common.exception.ApiException;
import com.socialapp.common.security.CurrentUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

/**
 * Real PostgreSQL tests for AccountRepository.findByIdForUpdate, same-transaction
 * refresh-token revocation on ban, and uk_accounts_active_phone conflict handling on unban.
 */
@DataJpaTest(properties = {
        "spring.config.import=",
        "spring.datasource.url=${AUTH_TEST_POSTGRES_URL:jdbc:postgresql://127.0.0.1:5432/auth_bootstrap_test}",
        "spring.jpa.hibernate.ddl-auto=validate",
        "security.admin-bootstrap-token=postgres-test-bootstrap-secret-at-least-32-bytes"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@EnabledIfEnvironmentVariable(named = "RUN_NATIVE_POSTGRES_TESTS", matches = "true")
@Import({AccountAdminService.class, RevokedAccountRegistry.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AccountAdminPostgresTest {

    @Autowired
    private AccountAdminService service;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private RefreshTokenRepository refreshTokens;

    @MockBean
    private StringRedisTemplate redis;

    @MockBean
    private KafkaTemplate<String, Object> kafka;

    @BeforeEach
    void cleanDatabase() {
        refreshTokens.deleteAll();
        accounts.deleteAll();
        reset(redis, kafka);
    }

    @AfterEach
    void clearContext() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void banAndUnban_lockAccountRevokeTokensAndEnforceActivePhoneConstraint() {
        Account target = accounts.saveAndFlush(Account.builder()
                .id("acc-target")
                .email("target@example.test")
                .passwordHash("hash")
                .fullName("Target User")
                .phone("+84901234567")
                .status(AccountStatus.ACTIVE)
                .roles(new ArrayList<>(List.of("USER")))
                .build());
        refreshTokens.saveAndFlush(RefreshToken.builder()
                .accountId(target.getId())
                .token("rt-1")
                .expiresAt(Instant.now().plusSeconds(3600))
                .revoked(false)
                .build());

        CurrentUserContext.setForTests("admin-1", List.of("USER", "ADMIN"));
        assertThat(service.ban("acc-target", "policy violation").status()).isEqualTo(AccountStatus.BANNED);

        assertThat(accounts.findById("acc-target").orElseThrow().getStatus()).isEqualTo(AccountStatus.BANNED);
        assertThat(refreshTokens.findByToken("rt-1").orElseThrow().isRevoked()).isTrue();

        // Another active account claims the phone while acc-target is banned -> unban fails with 409 PHONE_ALREADY_IN_USE
        accounts.saveAndFlush(Account.builder()
                .id("acc-other")
                .email("other@example.test")
                .passwordHash("hash")
                .fullName("Other User")
                .phone("+84901234567")
                .status(AccountStatus.ACTIVE)
                .roles(new ArrayList<>(List.of("USER")))
                .build());

        assertThatThrownBy(() -> service.unban("acc-target", "appeal"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(((ApiException) ex).getCode()).isEqualTo("PHONE_ALREADY_IN_USE");
                });
        assertThat(accounts.findById("acc-target").orElseThrow().getStatus()).isEqualTo(AccountStatus.BANNED);

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(kafka, org.mockito.Mockito.atLeast(2)).send(eq(KafkaTopics.ADMIN_AUDIT), eq("acc-target"), captor.capture());
        assertThat(captor.getAllValues())
                .map(e -> ((AdminAuditEvent) e).outcome())
                .contains(AdminAuditEvent.OUTCOME_SUCCESS, AdminAuditEvent.OUTCOME_FAILED);
    }
}
