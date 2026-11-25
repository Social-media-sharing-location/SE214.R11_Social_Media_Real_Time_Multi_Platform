package com.socialapp.post.service;

import com.socialapp.post.client.FanpageAuthorizationClient;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlaceFanpageVerifierTest {
    private final FanpageAuthorizationClient client = mock(FanpageAuthorizationClient.class);
    private final PlaceFanpageVerifier verifier = new PlaceFanpageVerifier(client);

    @Test
    void acceptsOnlyTheOfficialFanpageOfThePlaceWhenTheUserMayActForIt() {
        when(client.isOfficialFanpage("page", "place")).thenReturn(true);
        when(client.canManagePosts("page", "admin")).thenReturn(true);
        assertThat(verifier.isOfficialFanpageManager("page", "place", "admin")).isTrue();
    }

    @Test
    void anotherPlacesFanpageIsRefusedWithoutAskingAboutTheUser() {
        when(client.isOfficialFanpage("page", "place")).thenReturn(false);
        assertThat(verifier.isOfficialFanpageManager("page", "place", "admin")).isFalse();
        verify(client, never()).canManagePosts("page", "admin");
    }

    @Test
    void anOfficialFanpageIsRefusedForSomeoneWhoCannotActForIt() {
        when(client.isOfficialFanpage("page", "place")).thenReturn(true);
        when(client.canManagePosts("page", "stranger")).thenReturn(false);
        assertThat(verifier.isOfficialFanpageManager("page", "place", "stranger")).isFalse();
    }

    @Test
    void blankInputAndAVerifierWithoutFanpageServiceDenyEverything() {
        assertThat(verifier.isOfficialFanpageManager(" ", "place", "admin")).isFalse();
        assertThat(verifier.isOfficialFanpageManager("page", null, "admin")).isFalse();
        assertThat(verifier.isOfficialFanpageManager("page", "place", "")).isFalse();
        assertThat(new PlaceFanpageVerifier().isOfficialFanpageManager("page", "place", "admin")).isFalse();
    }

    @Test
    void fanpageServiceFailureIsAServiceUnavailableNotASilentNo() {
        when(client.isOfficialFanpage("page", "place")).thenThrow(new IllegalStateException("fanpage-service down"));
        assertThatThrownBy(() -> verifier.isOfficialFanpageManager("page", "place", "admin"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, failure -> {
                    assertThat(failure.status()).isEqualTo(503);
                    assertThat(failure.code()).isEqualTo("SERVICE_UNAVAILABLE");
                });
    }
}
