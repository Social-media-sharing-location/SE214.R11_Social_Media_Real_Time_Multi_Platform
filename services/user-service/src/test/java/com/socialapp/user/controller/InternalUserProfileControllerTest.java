package com.socialapp.user.controller;

import com.socialapp.user.entity.UserProfile;
import com.socialapp.user.repository.UserProfileRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InternalUserProfileControllerTest {

    @Test
    void displayNamesReturnsTrimmedNonBlankNamesForDistinctIds() {
        UserProfileRepository repo = mock(UserProfileRepository.class);
        when(repo.findByIdIn(List.of("u1", "u2", "u3"))).thenReturn(List.of(
                UserProfile.builder().id("u1").fullName("  Nguyễn Văn A  ").build(),
                UserProfile.builder().id("u2").fullName("   ").build(),
                UserProfile.builder().id("u3").fullName("Trần Thị B").build()
        ));

        InternalUserProfileController controller = new InternalUserProfileController(repo);
        Map<String, String> result = controller.displayNames("u1, u2, u1, , u3");

        assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of(
                "u1", "Nguyễn Văn A",
                "u3", "Trần Thị B"
        ));
        verify(repo).findByIdIn(List.of("u1", "u2", "u3"));
    }

    @Test
    void displayNamesReturnsEmptyMapOnBlankInput() {
        UserProfileRepository repo = mock(UserProfileRepository.class);
        InternalUserProfileController controller = new InternalUserProfileController(repo);
        assertThat(controller.displayNames("  ,  ")).isEmpty();
    }
}
