package com.socialapp.common.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CurrentUserContextTest {

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void hasAdminRole_acceptsAdminAndRoleAdminWithWhitespaceAndRejectsOthers() {
        assertThat(CurrentUserContext.hasAdminRole()).isFalse();

        CurrentUserContext.setForTests("u1", List.of("USER", "FANPAGE"));
        assertThat(CurrentUserContext.hasAdminRole()).isFalse();

        CurrentUserContext.setForTests("u2", Arrays.asList(null, "ADMIN_FAKE", ""));
        assertThat(CurrentUserContext.hasAdminRole()).isFalse();

        CurrentUserContext.setForTests("a1", List.of("ADMIN"));
        assertThat(CurrentUserContext.hasAdminRole()).isTrue();

        CurrentUserContext.setForTests("a2", List.of("USER", " ROLE_ADMIN "));
        assertThat(CurrentUserContext.hasAdminRole()).isTrue();

        assertThat(CurrentUserContext.hasAdminRole(null)).isFalse();
        assertThat(CurrentUserContext.hasAdminRole(List.of("USER"))).isFalse();
        assertThat(CurrentUserContext.hasAdminRole(List.of("ADMIN"))).isTrue();
        assertThat(CurrentUserContext.hasAdminRole(List.of("ROLE_ADMIN"))).isTrue();
        assertThat(CurrentUserContext.hasAdminRole(List.of(" ROLE_ADMIN "))).isTrue();
    }
}
