package com.socialapp.user.controller;

import com.socialapp.user.entity.UserProfile;
import com.socialapp.user.repository.UserProfileRepository;
import io.swagger.v3.oas.annotations.Hidden;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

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

    @Test
    void readReceiptsReturnsStoredPreferenceOrDefaultsToTrue() {
        UserProfileRepository repo = mock(UserProfileRepository.class);
        when(repo.findById("u-off")).thenReturn(Optional.of(
                UserProfile.builder().id("u-off").fullName("Off").readReceiptsEnabled(false).build()));
        when(repo.findById("u-missing")).thenReturn(Optional.empty());

        InternalUserProfileController controller = new InternalUserProfileController(repo);
        assertThat(controller.readReceipts("u-off")).containsEntry("readReceiptsEnabled", false);
        assertThat(controller.readReceipts("u-missing")).containsEntry("readReceiptsEnabled", true);
    }

    @Test
    void internalControllersAreHiddenFromOpenApi() {
        assertThat(InternalUserProfileController.class.isAnnotationPresent(Hidden.class)).isTrue();
        assertThat(InternalRelationshipController.class.isAnnotationPresent(Hidden.class)).isTrue();
    }
}
