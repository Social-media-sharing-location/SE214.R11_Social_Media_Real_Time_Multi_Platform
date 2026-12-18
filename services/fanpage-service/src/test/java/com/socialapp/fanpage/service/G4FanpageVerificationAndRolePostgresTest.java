package com.socialapp.fanpage.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.common.security.HeaderAuthFilter;
import com.socialapp.fanpage.client.FanpageMediaClient;
import com.socialapp.fanpage.client.PlaceClient;
import com.socialapp.fanpage.controller.AmenityController;
import com.socialapp.fanpage.controller.FanpageController;
import com.socialapp.fanpage.controller.FanpagePlaceProfileController;
import com.socialapp.fanpage.controller.FanpageProfileExceptionHandler;
import com.socialapp.fanpage.controller.FanpageVerificationController;
import com.socialapp.fanpage.controller.InternalFanpageAuthorizationController;
import com.socialapp.fanpage.controller.InternalFanpageChatController;
import com.socialapp.fanpage.entity.VerificationStatus;
import com.socialapp.fanpage.repository.AmenityDefinitionRepository;
import com.socialapp.fanpage.repository.FanpageDeclaredAmenityRepository;
import com.socialapp.fanpage.repository.FanpagePlaceVerificationRepository;
import com.socialapp.fanpage.repository.FanpagePromotionRepository;
import com.socialapp.fanpage.repository.FanpageRepository;
import com.socialapp.fanpage.repository.FanpageSelfDeclaredProfileRepository;
import com.socialapp.fanpage.repository.PageAdminRepository;
import com.socialapp.fanpage.repository.PageFollowerRepository;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SE214-47 (Issue #87) Gate G4 PostgreSQL acceptance tests for fanpage-service:
 * - AT-31: OWNER-only verification submission, anti-escalation guard, Platform-Admin-only owner transfer.
 * - AT-32: 1:1 Official Fanpage uniqueness per Place with conflict flagging and zero duplicate officials.
 * - AT-33/34: Internal place-access / chat-access / chat-managers and self-declared branch profile guard.
 * - AT-48: Closed/relocated Place blocks Fanpage verification submission with 409 PLACE_CLOSED.
 */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class G4FanpageVerificationAndRolePostgresTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    private JdbcTemplate adminJdbc;
    private JdbcTemplate jdbc;
    private String schema;
    private EntityManagerFactory emf;
    private FanpageRepository fanpageRepo;
    private FanpagePlaceVerificationRepository verificationRepo;
    private PlaceClient placeClient;
    private FanpageMediaClient mediaClient;
    private MockMvc mvc;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        adminJdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "se214_g4_fp_" + UUID.randomUUID().toString().replace("-", "");
        adminJdbc.execute("create schema " + schema);

        String schemaUrl = url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
        DriverManagerDataSource ds = new DriverManagerDataSource(schemaUrl, user, password);

        LocalContainerEntityManagerFactoryBean factoryBean = new LocalContainerEntityManagerFactoryBean();
        factoryBean.setDataSource(ds);
        factoryBean.setPackagesToScan("com.socialapp.fanpage.entity");
        factoryBean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        Properties jpaProps = new Properties();
        jpaProps.put("hibernate.hbm2ddl.auto", "create");
        jpaProps.put("hibernate.default_schema", schema);
        jpaProps.put("hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy");
        factoryBean.setJpaProperties(jpaProps);
        factoryBean.afterPropertiesSet();
        emf = factoryBean.getObject();

        JpaTransactionManager txManager = new JpaTransactionManager(emf);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(emf);
        var txAdvice = new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource());
        var repoFactory = new JpaRepositoryFactory(sharedEm);

        fanpageRepo = repoFactory.getRepository(FanpageRepository.class);
        PageFollowerRepository followerRepo = repoFactory.getRepository(PageFollowerRepository.class);
        PageAdminRepository adminRepo = repoFactory.getRepository(PageAdminRepository.class);
        verificationRepo = repoFactory.getRepository(FanpagePlaceVerificationRepository.class);
        AmenityDefinitionRepository amenityRepo = repoFactory.getRepository(AmenityDefinitionRepository.class);
        FanpageSelfDeclaredProfileRepository profileRepo = repoFactory.getRepository(FanpageSelfDeclaredProfileRepository.class);
        FanpageDeclaredAmenityRepository declaredAmenityRepo = repoFactory.getRepository(FanpageDeclaredAmenityRepository.class);
        FanpagePromotionRepository promotionRepo = repoFactory.getRepository(FanpagePromotionRepository.class);

        placeClient = mock(PlaceClient.class);
        mediaClient = mock(FanpageMediaClient.class);
        KafkaTemplate<String, Object> kafkaTemplate = mock(KafkaTemplate.class);
        jdbc = new JdbcTemplate(ds);
        JdbcTemplate jdbcTemplate = jdbc;

        FanpageService fanpageService = proxy(
                new FanpageService(fanpageRepo, followerRepo, adminRepo, kafkaTemplate), txAdvice);
        FanpageVerificationService verificationService = proxy(
                new FanpageVerificationService(fanpageRepo, adminRepo, verificationRepo, profileRepo, declaredAmenityRepo, promotionRepo, placeClient, mediaClient, jdbcTemplate, sharedEm, kafkaTemplate),
                txAdvice);
        FanpageChatAccessService chatAccessService = new FanpageChatAccessService(fanpageRepo, adminRepo, sharedEm);
        FanpagePlaceProfileService profileService = new FanpagePlaceProfileService(
                fanpageRepo, adminRepo, amenityRepo, profileRepo, declaredAmenityRepo,
                mediaClient, kafkaTemplate, txManager, mapper,
                Clock.fixed(Instant.parse("2026-11-27T07:00:00Z"), ZoneOffset.UTC));
        profileService.ensureAmenitiesSeeded();

        mvc = MockMvcBuilders.standaloneSetup(
                        new FanpageController(fanpageService, mapper),
                        new FanpageVerificationController(verificationService),
                        new FanpagePlaceProfileController(profileService),
                        new AmenityController(profileService),
                        new InternalFanpageAuthorizationController(fanpageService, verificationService),
                        new InternalFanpageChatController(chatAccessService))
                .setControllerAdvice(new FanpageProfileExceptionHandler(), new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .addFilters(new HeaderAuthFilter())
                .build();
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clearForTests();
        if (emf != null) {
            emf.close();
        }
        if (adminJdbc != null && schema != null) {
            adminJdbc.execute("drop schema " + schema + " cascade");
        }
    }

    @Test
    void at31_at32_onlyOwnerAppliesForVerificationAndOnlyOneOfficialFanpagePerPlaceSucceeds() throws Exception {
        String fp1 = createFanpage("owner-1", "Highland G4 Official", "Cafe");
        String fp2 = createFanpage("owner-2", "Highland G4 Rival", "Cafe");

        // Owner adds ADMIN and EDITOR on fp1
        mvc.perform(post("/api/pages/" + fp1 + "/admins")
                        .header("X-User-Id", "owner-1").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"admin-1\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/pages/" + fp1 + "/admins")
                        .header("X-User-Id", "owner-1").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"editor-1\",\"role\":\"EDITOR\"}"))
                .andExpect(status().isOk());

        when(placeClient.getPlace("place-cafe-1")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-cafe-1", "Highland Q1", "cafe", "ACTIVE")));
        when(mediaClient.get("m-space-1")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("m-space-1", "owner-1", "/api/media/m-space-1/content/s.jpg", "image/jpeg", "PAGE")));
        when(mediaClient.get("m-menu-1")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("m-menu-1", "owner-1", "/api/media/m-menu-1/content/m.jpg", "image/jpeg", "PAGE")));
        when(mediaClient.get("m-space-2")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("m-space-2", "owner-2", "/api/media/m-space-2/content/s2.jpg", "image/jpeg", "PAGE")));
        when(mediaClient.get("m-menu-2")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("m-menu-2", "owner-2", "/api/media/m-menu-2/content/m2.jpg", "image/jpeg", "PAGE")));

        String validFoodVerification = """
                {
                  "fanpageId": "%s",
                  "placeId": "place-cafe-1",
                  "businessCategory": "Cafe",
                  "evidence": [
                    {"mediaId": "m-space-1", "type": "SPACE"},
                    {"mediaId": "m-menu-1", "type": "MENU"}
                  ],
                  "businessRegistration": "DKKD-G4-01"
                }
                """;

        // AT-31: ADMIN, EDITOR, and outsider cannot submit Official verification
        for (String nonOwner : new String[]{"admin-1", "editor-1", "outsider-1"}) {
            mvc.perform(post("/api/pages/" + fp1 + "/verifications")
                            .header("X-User-Id", nonOwner).header("X-User-Roles", "USER")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(validFoodVerification.formatted(fp1)))
                    .andExpect(status().isForbidden());
        }

        // BR-15: Cafe verification missing MENU photo -> 400
        mvc.perform(post("/api/pages/" + fp1 + "/verifications")
                        .header("X-User-Id", "owner-1").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fanpageId": "%s",
                                  "placeId": "place-cafe-1",
                                  "businessCategory": "Cafe",
                                  "evidence": [{"mediaId": "m-space-only", "type": "SPACE"}]
                                }
                                """.formatted(fp1)))
                .andExpect(status().isBadRequest());

        // Both owners submit valid PENDING requests for the same Place
        String v1 = json(mvc.perform(post("/api/pages/" + fp1 + "/verifications")
                        .header("X-User-Id", "owner-1").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validFoodVerification.formatted(fp1)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andReturn()).path("data").path("id").asText();

        String v2 = json(mvc.perform(post("/api/pages/" + fp2 + "/verifications")
                        .header("X-User-Id", "owner-2").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fanpageId": "%s",
                                  "placeId": "place-cafe-1",
                                  "businessCategory": "Cafe",
                                  "evidence": [
                                    {"mediaId": "m-space-2", "type": "SPACE"},
                                    {"mediaId": "m-menu-2", "type": "MENU"}
                                  ],
                                  "businessRegistration": "DKKD-G4-02"
                                }
                                """.formatted(fp2)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andReturn()).path("data").path("id").asText();

        // Non-admin user cannot approve verification -> 403
        mvc.perform(post("/api/fanpage-verifications/" + v1 + "/decision")
                        .header("X-User-Id", "owner-1").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"APPROVE\"}"))
                .andExpect(status().isForbidden());

        // Platform ADMIN approves v1 -> fp1 becomes Official for place-cafe-1
        mvc.perform(post("/api/fanpage-verifications/" + v1 + "/decision")
                        .header("X-User-Id", "sys-admin").header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"APPROVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.reviewedBy").value("sys-admin"));

        // Repeated approve on v1 is idempotent
        mvc.perform(post("/api/fanpage-verifications/" + v1 + "/decision")
                        .header("X-User-Id", "sys-admin").header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"APPROVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));

        // AT-32: Approving v2 for the same Place -> 409 Conflict, v2 saved as CONFLICT, fp2 stays unverified!
        mvc.perform(post("/api/fanpage-verifications/" + v2 + "/decision")
                        .header("X-User-Id", "sys-admin").header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"APPROVE\"}"))
                .andExpect(status().isConflict());

        assertThat(verificationRepo.findById(v2).orElseThrow().getStatus()).isEqualTo(VerificationStatus.CONFLICT);
        assertThat(fanpageRepo.findById(fp1).orElseThrow().isVerified()).isTrue();
        assertThat(fanpageRepo.findById(fp1).orElseThrow().getOfficialPlaceId()).isEqualTo("place-cafe-1");
        assertThat(fanpageRepo.findById(fp2).orElseThrow().isVerified()).isFalse();
        assertThat(fanpageRepo.findById(fp2).orElseThrow().getOfficialPlaceId()).isNull();

        // Internal authorization & chat access endpoints match DB truth
        mvc.perform(get("/internal/pages/" + fp1 + "/is-official/place-cafe-1"))
                .andExpect(status().isOk())
                .andExpect(content().string("true"));
        mvc.perform(get("/internal/pages/" + fp2 + "/is-official/place-cafe-1"))
                .andExpect(status().isOk())
                .andExpect(content().string("false"));
        mvc.perform(get("/internal/pages/places/place-cafe-1/official-page-id"))
                .andExpect(status().isOk())
                .andExpect(content().string(fp1));

        mvc.perform(get("/internal/pages/" + fp1 + "/place-access")
                        .param("placeId", "place-cafe-1").param("userId", "owner-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.officialForPlace").value(true))
                .andExpect(jsonPath("$.manager").value(true));
        mvc.perform(get("/internal/pages/" + fp1 + "/place-access")
                        .param("placeId", "place-cafe-1").param("userId", "outsider-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.officialForPlace").value(true))
                .andExpect(jsonPath("$.manager").value(false));

        mvc.perform(get("/internal/fanpages/" + fp1 + "/chat-access").param("userId", "admin-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.official").value(true))
                .andExpect(jsonPath("$.manager").value(true));
        mvc.perform(get("/internal/fanpages/" + fp1 + "/chat-managers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", containsInAnyOrder("owner-1", "admin-1", "editor-1")));
        mvc.perform(get("/internal/fanpages/" + fp2 + "/chat-access").param("userId", "owner-2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.official").value(false))
                .andExpect(jsonPath("$.manager").value(false));
    }

    @Test
    void at31_at48_roleEscalationBlockedPlatformAdminTransfersOwnerAndClosedPlaceRefusesVerification() throws Exception {
        String fp = createFanpage("owner-1", "Role Guard Cafe", "Cafe");
        mvc.perform(post("/api/pages/" + fp + "/admins")
                        .header("X-User-Id", "owner-1").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"admin-1\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/pages/" + fp + "/admins")
                        .header("X-User-Id", "owner-1").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"editor-1\",\"role\":\"EDITOR\"}"))
                .andExpect(status().isOk());

        // ADMIN cannot self-escalate to OWNER or remove OWNER
        mvc.perform(post("/api/pages/" + fp + "/admins")
                        .header("X-User-Id", "admin-1").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"admin-1\",\"role\":\"OWNER\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/pages/" + fp + "/admins/owner-1")
                        .header("X-User-Id", "admin-1").header("X-User-Roles", "USER"))
                .andExpect(status().isForbidden());

        // OWNER cannot assign OWNER via regular /admins or remove self
        mvc.perform(post("/api/pages/" + fp + "/admins")
                        .header("X-User-Id", "owner-1").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"admin-1\",\"role\":\"OWNER\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("OWNER_ESCALATION_FORBIDDEN"));
        mvc.perform(delete("/api/pages/" + fp + "/admins/owner-1")
                        .header("X-User-Id", "owner-1").header("X-User-Roles", "USER"))
                .andExpect(status().isBadRequest());

        // Non-platform-admin OWNER cannot call owner-transfer -> 403
        mvc.perform(post("/api/pages/" + fp + "/owner-transfer")
                        .header("X-User-Id", "owner-1").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newOwnerUserId\":\"admin-1\",\"demotePreviousOwnerTo\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());

        // Platform ADMIN executes owner-transfer -> admin-1 becomes OWNER, owner-1 demoted to ADMIN
        mvc.perform(post("/api/pages/" + fp + "/owner-transfer")
                        .header("X-User-Id", "sys-admin").header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newOwnerUserId\":\"admin-1\",\"demotePreviousOwnerTo\":\"ADMIN\",\"reason\":\"Handover\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.previousOwnerId").value("owner-1"))
                .andExpect(jsonPath("$.data.newOwnerId").value("admin-1"));

        assertThat(fanpageRepo.findById(fp).orElseThrow().getOwnerId()).isEqualTo("admin-1");

        // New OWNER removes editor-1 -> internal can-post flips immediately to false
        mvc.perform(delete("/api/pages/" + fp + "/admins/editor-1")
                        .header("X-User-Id", "admin-1").header("X-User-Roles", "USER"))
                .andExpect(status().isOk());
        mvc.perform(get("/internal/pages/" + fp + "/managers/editor-1/can-post"))
                .andExpect(status().isOk())
                .andExpect(content().string("false"));

        // AT-48: Closed / relocated Place cannot accept verification submissions (409 PLACE_CLOSED)
        when(placeClient.getPlace("place-closed")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-closed", "Closed Shop", "cafe", "PERMANENTLY_CLOSED")));
        when(placeClient.getPlace("place-relocated")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-relocated", "Moved Shop", "cafe", "RELOCATED")));

        for (String closedId : new String[]{"place-closed", "place-relocated"}) {
            mvc.perform(post("/api/pages/" + fp + "/verifications")
                            .header("X-User-Id", "admin-1").header("X-User-Roles", "USER")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "fanpageId": "%s",
                                      "placeId": "%s",
                                      "businessCategory": "Cafe",
                                      "evidence": [
                                        {"mediaId": "m-s", "type": "SPACE"},
                                        {"mediaId": "m-m", "type": "MENU"}
                                      ]
                                    }
                                    """.formatted(fp, closedId)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PLACE_CLOSED"));
        }
    }

    @Test
    void at34_selfDeclaredPlaceProfileRequiresOfficialFanpageAndIsReadableAnonymously() throws Exception {
        String fp = createFanpage("owner-p", "Self Declared Cafe", "Cafe");
        when(placeClient.getPlace("place-cafe-2")).thenReturn(
                ApiResponse.success(new PlaceClient.PlaceDto("place-cafe-2", "Cafe G4 Branch 2", "cafe", "ACTIVE")));
        when(mediaClient.get("m-s2")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("m-s2", "owner-p", "/api/media/m-s2/content/s2.jpg", "image/jpeg", "PAGE")));
        when(mediaClient.get("m-m2")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("m-m2", "owner-p", "/api/media/m-m2/content/m2.jpg", "image/jpeg", "PAGE")));

        // Before verification: cannot publish self-declared profile -> 403
        mvc.perform(put("/api/pages/" + fp + "/place-profile")
                        .header("X-User-Id", "owner-p").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amenityIds\":[\"wifi\"]}"))
                .andExpect(status().isForbidden());

        // Submit + approve Official verification
        String verifId = json(mvc.perform(post("/api/pages/" + fp + "/verifications")
                        .header("X-User-Id", "owner-p").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fanpageId": "%s",
                                  "placeId": "place-cafe-2",
                                  "businessCategory": "Cafe",
                                  "evidence": [
                                    {"mediaId": "m-s2", "type": "SPACE"},
                                    {"mediaId": "m-m2", "type": "MENU"}
                                  ]
                                }
                                """.formatted(fp)))
                .andExpect(status().isCreated())
                .andReturn()).path("data").path("id").asText();

        mvc.perform(post("/api/fanpage-verifications/" + verifId + "/decision")
                        .header("X-User-Id", "sys-admin").header("X-User-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"APPROVE\"}"))
                .andExpect(status().isOk());

        // Official manager publishes self-declared amenities; outsider is refused
        mvc.perform(put("/api/pages/" + fp + "/place-profile")
                        .header("X-User-Id", "outsider-p").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amenityIds\":[\"wifi\"]}"))
                .andExpect(status().isForbidden());

        mvc.perform(put("/api/pages/" + fp + "/place-profile")
                        .header("X-User-Id", "owner-p").header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amenityIds\":[\"wifi\",\"parking\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fanpageId").value(fp))
                .andExpect(jsonPath("$.data.placeId").value("place-cafe-2"))
                .andExpect(jsonPath("$.data.amenityIds", containsInAnyOrder("wifi", "parking")));

        // Anonymous guest can read self-declared branch profile by placeId and fanpageId
        mvc.perform(get("/api/places/place-cafe-2/fanpage-profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fanpageId").value(fp))
                .andExpect(jsonPath("$.data.amenityIds", containsInAnyOrder("wifi", "parking")));
        mvc.perform(get("/api/pages/" + fp + "/place-profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.placeId").value("place-cafe-2"));
    }

    @Test
    void placeMergeTransfersTheSingleOfficialFanpageAndRejectsDualOfficialConflict() throws Exception {
        String officialId = createFanpage("owner-merge", "Merge Official", "Cafe");
        jdbc.update("update fanpages set verified=true,official_place_id='source-place' where id=?", officialId);
        String verificationId = "verification-merge";
        jdbc.update("insert into fanpage_place_verifications(id,fanpage_id,place_id,applicant_id,status,created_at,updated_at) "
                + "values (?,?,?,'owner-merge','APPROVED',current_timestamp,current_timestamp)",
                verificationId, officialId, "source-place");
        jdbc.update("insert into fanpage_self_declared_profiles(fanpage_id,place_id,opening_hours,gallery_images,menu_images,"
                        + "catalog_images,menu_items,catalog_items,updated_by,created_at,updated_at) "
                        + "values (?,'source-place','{}','[]','[]','[]','[]','[]','owner-merge',current_timestamp,current_timestamp)",
                officialId);
        jdbc.update("insert into fanpage_declared_amenities(fanpage_id,amenity_id,place_id) "
                        + "values (?,'wifi','source-place')", officialId);
        jdbc.update("insert into fanpage_promotions(id,fanpage_id,place_id,type,title,summary,audience,status,"
                        + "media_items,created_by,updated_by,created_at,updated_at,version) "
                        + "values ('promo-merge',?,'source-place','PROMOTION','Merge Offer','Details','PUBLIC','ACTIVE',"
                        + "'[]','owner-merge','owner-merge',current_timestamp,current_timestamp,0)", officialId);

        mvc.perform(put("/internal/pages/places/source-place/merge-into/target-place"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.officialFanpageId").value(officialId))
                .andExpect(jsonPath("$.transferred").value(true));
        assertThat(jdbc.queryForObject("select official_place_id from fanpages where id=?", String.class, officialId)).isEqualTo("target-place");
        assertThat(jdbc.queryForObject("select place_id from fanpage_place_verifications where id=?", String.class, verificationId)).isEqualTo("target-place");
        assertThat(jdbc.queryForObject("select place_id from fanpage_self_declared_profiles where fanpage_id=?", String.class, officialId)).isEqualTo("target-place");
        assertThat(jdbc.queryForObject("select place_id from fanpage_declared_amenities where fanpage_id=? and amenity_id='wifi'", String.class, officialId)).isEqualTo("target-place");
        assertThat(jdbc.queryForObject("select place_id from fanpage_promotions where id='promo-merge'", String.class)).isEqualTo("target-place");

        String competingId = createFanpage("owner-competing", "Competing Official", "Cafe");
        jdbc.update("update fanpages set verified=true,official_place_id='source-2' where id=?", competingId);
        mvc.perform(put("/internal/pages/places/source-2/merge-into/target-place"))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("select official_place_id from fanpages where id=?", String.class, competingId)).isEqualTo("source-2");
        assertThat(jdbc.queryForObject("select official_place_id from fanpages where id=?", String.class, officialId)).isEqualTo("target-place");
    }

    private String createFanpage(String ownerId, String name, String category) throws Exception {
        MvcResult result = mvc.perform(post("/api/pages")
                        .header("X-User-Id", ownerId).header("X-User-Roles", "USER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"category\":\"" + category + "\",\"description\":\"G4 test\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        return json(result).path("data").path("id").asText();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString());
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(T target, TransactionInterceptor advice) {
        ProxyFactory pf = new ProxyFactory(target);
        pf.addAdvice(advice);
        return (T) pf.getProxy();
    }
}
