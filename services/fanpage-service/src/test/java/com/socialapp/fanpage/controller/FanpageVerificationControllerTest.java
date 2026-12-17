package com.socialapp.fanpage.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.exception.ConflictException;
import com.socialapp.common.exception.ForbiddenException;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.fanpage.dto.EvidenceItem;
import com.socialapp.fanpage.dto.EvidenceType;
import com.socialapp.fanpage.dto.SubmitVerificationRequest;
import com.socialapp.fanpage.dto.VerificationDecisionRequest;
import com.socialapp.fanpage.dto.VerificationResponse;
import com.socialapp.fanpage.entity.VerificationStatus;
import com.socialapp.fanpage.service.FanpageVerificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class FanpageVerificationControllerTest {

    private MockMvc mockMvc;

    @Mock
    private FanpageVerificationService verificationService;

    @InjectMocks
    private FanpageVerificationController controller;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();
    }

    private VerificationResponse sampleResponse(VerificationStatus status) {
        return new VerificationResponse(
                "verif-1",
                "page-1",
                "place-1",
                "user-1",
                status,
                List.of("media-1", "media-2"),
                "Café",
                "DKKD-123",
                "0901234567",
                "email@test.com",
                "note",
                null,
                null,
                null,
                Instant.now(),
                Instant.now()
        );
    }

    @Test
    void submit_returnsCreated() throws Exception {
        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", "Café", List.of("media-1", "media-2"), "DKKD", "090", "e@c.com", "note");

        when(verificationService.submitVerification(any())).thenReturn(sampleResponse(VerificationStatus.PENDING));

        mockMvc.perform(post("/api/fanpage-verifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("verif-1"))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }

    @Test
    void submitForPage_returnsCreated() throws Exception {
        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", "Café", List.of("media-1", "media-2"), "DKKD", "090", "e@c.com", "note");

        when(verificationService.submitVerification(any())).thenReturn(sampleResponse(VerificationStatus.PENDING));

        mockMvc.perform(post("/api/pages/page-1/verifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.fanpageId").value("page-1"));
    }

    @Test
    void submitForPage_withStructuredEvidence_passesEvidenceToService() throws Exception {
        SubmitVerificationRequest request = new SubmitVerificationRequest(
                "page-1", "place-1", "Café", null,
                List.of(new EvidenceItem("m-space", EvidenceType.SPACE), new EvidenceItem("m-menu", EvidenceType.MENU)),
                "DKKD", "090", "e@c.com", "note");

        ArgumentCaptor<SubmitVerificationRequest> captor = ArgumentCaptor.forClass(SubmitVerificationRequest.class);
        when(verificationService.submitVerification(captor.capture())).thenReturn(sampleResponse(VerificationStatus.PENDING));

        mockMvc.perform(post("/api/pages/page-1/verifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true));

        assertThat(captor.getValue().fanpageId()).isEqualTo("page-1");
        assertThat(captor.getValue().evidence()).hasSize(2);
        assertThat(captor.getValue().evidence().get(0).type()).isEqualTo(EvidenceType.SPACE);
        assertThat(captor.getValue().evidence().get(1).type()).isEqualTo(EvidenceType.MENU);
    }

    @Test
    void getById_returnsOk() throws Exception {
        when(verificationService.getVerification("verif-1")).thenReturn(sampleResponse(VerificationStatus.PENDING));

        mockMvc.perform(get("/api/fanpage-verifications/verif-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("verif-1"));
    }

    @Test
    void getById_unauthorizedCaller_returnsForbidden403() throws Exception {
        when(verificationService.getVerification("verif-1"))
                .thenThrow(new ForbiddenException("Not authorized to view this verification request"));

        mockMvc.perform(get("/api/fanpage-verifications/verif-1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void list_returnsPageResponse() throws Exception {
        when(verificationService.listVerifications(eq(VerificationStatus.PENDING), any()))
                .thenReturn(new PageImpl<>(List.of(sampleResponse(VerificationStatus.PENDING))));

        mockMvc.perform(get("/api/fanpage-verifications?status=PENDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.content[0].id").value("verif-1"));
    }

    @Test
    void decide_approve_returnsOk() throws Exception {
        VerificationDecisionRequest request = new VerificationDecisionRequest("APPROVE", null);
        when(verificationService.reviewDecision(eq("verif-1"), any())).thenReturn(sampleResponse(VerificationStatus.APPROVED));

        mockMvc.perform(post("/api/fanpage-verifications/verif-1/decision")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("APPROVED"));
    }

    @Test
    void decide_conflict_returnsConflict409() throws Exception {
        VerificationDecisionRequest request = new VerificationDecisionRequest("APPROVE", null);
        when(verificationService.reviewDecision(eq("verif-2"), any()))
                .thenThrow(new ConflictException("FANPAGE_PLACE_CONFLICT: Place already has an active official fanpage"));

        mockMvc.perform(post("/api/fanpage-verifications/verif-2/decision")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("FANPAGE_PLACE_CONFLICT: Place already has an active official fanpage"));
    }

    @Test
    void decide_unauthorizedAdmin_returnsForbidden403() throws Exception {
        VerificationDecisionRequest request = new VerificationDecisionRequest("APPROVE", null);
        when(verificationService.reviewDecision(eq("verif-1"), any()))
                .thenThrow(new ForbiddenException("Admin access required"));

        mockMvc.perform(post("/api/fanpage-verifications/verif-1/decision")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false));
    }
}
