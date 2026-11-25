package com.socialapp.common.exception;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ContentAccessResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PlaceClosedContractTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void contentAccessResponse_deserializesLegacyThreeFieldAndFourFieldPayloads() throws Exception {
        ContentAccessResponse legacy = mapper.readValue(
                "{\"exists\":true,\"accessible\":false,\"ownerId\":\"author-1\"}",
                ContentAccessResponse.class);
        assertThat(legacy.exists()).isTrue();
        assertThat(legacy.accessible()).isFalse();
        assertThat(legacy.ownerId()).isEqualTo("author-1");
        assertThat(legacy.denialCode()).isNull();

        ContentAccessResponse closed = new ContentAccessResponse(
                true, false, "author-1", ContentAccessResponse.DENIAL_PLACE_CLOSED);
        String json = mapper.writeValueAsString(closed);
        assertThat(json).contains("\"denialCode\":\"PLACE_CLOSED\"");

        ContentAccessResponse roundTripped = mapper.readValue(json, ContentAccessResponse.class);
        assertThat(roundTripped).isEqualTo(closed);

        String withoutCodeJson = mapper.writeValueAsString(new ContentAccessResponse(true, true, "author-1"));
        assertThat(withoutCodeJson).doesNotContain("denialCode");
    }

    @Test
    void globalExceptionHandler_includesCodeWhenPresentAndPreservesLegacyEnvelopeWithoutCode() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<?> coded = handler.handleApiException(
                new ConflictException(ContentAccessResponse.DENIAL_PLACE_CLOSED, "Place is permanently closed"));
        assertThat(coded.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(coded.getBody()).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> body = (Map<String, Object>) coded.getBody();
        assertThat(body).containsEntry("success", false)
                .containsEntry("code", "PLACE_CLOSED")
                .containsEntry("message", "Place is permanently closed")
                .containsKey("timestamp");

        ResponseEntity<?> plain = handler.handleApiException(new ConflictException("Already exists"));
        assertThat(plain.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(plain.getBody()).isInstanceOf(com.socialapp.common.dto.ApiResponse.class);
    }
}
