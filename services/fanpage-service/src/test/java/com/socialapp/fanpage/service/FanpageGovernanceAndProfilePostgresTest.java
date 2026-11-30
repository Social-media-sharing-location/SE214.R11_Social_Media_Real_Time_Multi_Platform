package com.socialapp.fanpage.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.exception.GlobalExceptionHandler;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.fanpage.client.FanpageMediaClient;
import com.socialapp.fanpage.controller.AmenityController;
import com.socialapp.fanpage.controller.FanpageController;
import com.socialapp.fanpage.controller.FanpagePlaceProfileController;
import com.socialapp.fanpage.controller.FanpageProfileExceptionHandler;
import com.socialapp.fanpage.controller.InternalFanpageAmenitiesController;
import com.socialapp.fanpage.entity.AdminRole;
import com.socialapp.fanpage.entity.Fanpage;
import com.socialapp.fanpage.entity.PageAdmin;
import com.socialapp.fanpage.repository.AmenityDefinitionRepository;
import com.socialapp.fanpage.repository.FanpageDeclaredAmenityRepository;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SE214-42 PostgreSQL integration test for fanpage-service against an isolated schema.
 */
@EnabledIfEnvironmentVariable(named = "POST_TEST_POSTGRES_URL", matches = "jdbc:postgresql:.*")
class FanpageGovernanceAndProfilePostgresTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private JdbcTemplate adminJdbc;
    private String schema;
    private EntityManagerFactory emf;
    private JpaTransactionManager txManager;
    private FanpageRepository fanpageRepo;
    private PageAdminRepository adminRepo;
    private FanpageMediaClient mediaClient;
    private MockMvc mvc;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        String url = System.getenv("POST_TEST_POSTGRES_URL");
        String user = System.getenv().getOrDefault("POST_TEST_POSTGRES_USER", "postgres");
        String password = System.getenv().getOrDefault("POST_TEST_POSTGRES_PASSWORD", "");
        adminJdbc = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        schema = "se214_fp_" + UUID.randomUUID().toString().replace("-", "");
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

        txManager = new JpaTransactionManager(emf);
        var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(emf);
        var txAdvice = new TransactionInterceptor(txManager, new AnnotationTransactionAttributeSource());

        var repoFactory = new JpaRepositoryFactory(sharedEm);
        fanpageRepo = repoFactory.getRepository(FanpageRepository.class);
        PageFollowerRepository followerRepo = repoFactory.getRepository(PageFollowerRepository.class);
        adminRepo = repoFactory.getRepository(PageAdminRepository.class);
        AmenityDefinitionRepository amenityRepo = repoFactory.getRepository(AmenityDefinitionRepository.class);
        FanpageSelfDeclaredProfileRepository profileRepo = repoFactory.getRepository(FanpageSelfDeclaredProfileRepository.class);
        FanpageDeclaredAmenityRepository declaredAmenityRepo = repoFactory.getRepository(FanpageDeclaredAmenityRepository.class);

        mediaClient = mock(FanpageMediaClient.class);
        KafkaTemplate<String, Object> kafkaTemplate = mock(KafkaTemplate.class);

        FanpageService fanpageService = proxy(
                new FanpageService(fanpageRepo, followerRepo, adminRepo, kafkaTemplate), txAdvice);
        FanpagePlaceProfileService profileService = new FanpagePlaceProfileService(
                fanpageRepo, adminRepo, amenityRepo, profileRepo, declaredAmenityRepo,
                mediaClient, kafkaTemplate, txManager, mapper,
                Clock.fixed(Instant.parse("2026-11-27T01:00:00Z"), ZoneOffset.UTC));
        profileService.ensureAmenitiesSeeded();

        mvc = MockMvcBuilders.standaloneSetup(
                        new FanpageController(fanpageService, mapper),
                        new FanpagePlaceProfileController(profileService),
                        new AmenityController(profileService),
                        new InternalFanpageAmenitiesController(profileService))
                .setControllerAdvice(new FanpageProfileExceptionHandler(), new GlobalExceptionHandler())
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

    @SuppressWarnings("unchecked")
    private <T> T proxy(T target, TransactionInterceptor advice) {
        ProxyFactory pf = new ProxyFactory(target);
        pf.addAdvice(advice);
        return (T) pf.getProxy();
    }

    private void seedFanpage(String id, String name, String ownerId, String placeId, boolean verified) {
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            fanpageRepo.save(Fanpage.builder()
                    .id(id)
                    .name(name)
                    .category("Cafe")
                    .ownerId(ownerId)
                    .verified(verified)
                    .officialPlaceId(placeId)
                    .verifiedAt(verified ? Instant.now() : null)
                    .build());
            adminRepo.save(PageAdmin.builder()
                    .pageId(id)
                    .userId(ownerId)
                    .role(AdminRole.OWNER)
                    .addedAt(Instant.now())
                    .build());
        });
    }

    @Test
    void postgresEnforcesOwnerEscalationGuardPlatformTransferAndAmenityIntersection() throws Exception {
        seedFanpage("fp-a", "Cafe Branch A", "owner-a", "place-a", true);
        seedFanpage("fp-b", "Cafe Branch B", "owner-b", "place-b", true);
        new TransactionTemplate(txManager).executeWithoutResult(status ->
                adminRepo.save(PageAdmin.builder()
                        .pageId("fp-a").userId("admin-a").role(AdminRole.ADMIN).addedAt(Instant.now()).build()));

        when(mediaClient.get("img-a")).thenReturn(ApiResponse.success(
                new FanpageMediaClient.Media("img-a", "owner-a", "/api/media/img-a/content/a.jpg", "image/jpeg")));

        // Regular ADMIN cannot self-escalate to OWNER -> 403
        CurrentUserContext.setForTests("admin-a", List.of("USER"));
        mvc.perform(post("/api/pages/fp-a/admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"admin-a\",\"role\":\"OWNER\"}"))
                .andExpect(status().isForbidden());

        // Platform ADMIN transfers ownership -> 200 OK
        CurrentUserContext.setForTests("sys-admin", List.of("ADMIN"));
        mvc.perform(post("/api/pages/fp-a/owner-transfer")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newOwnerUserId\":\"admin-a\",\"demotePreviousOwnerTo\":\"ADMIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.newOwnerId").value("admin-a"));

        assertThat(fanpageRepo.findById("fp-a").orElseThrow().getOwnerId()).isEqualTo("admin-a");

        // Self-declared amenities & intersection query on real Postgres
        CurrentUserContext.setForTests("owner-a", List.of("USER")); // demoted to ADMIN, still a manager!
        mvc.perform(put("/api/pages/fp-a/place-profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"galleryImageIds\":[\"img-a\"],\"amenityIds\":[\"wifi\",\"parking\"]}"))
                .andExpect(status().isOk());

        CurrentUserContext.setForTests("owner-b", List.of("USER"));
        mvc.perform(put("/api/pages/fp-b/place-profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amenityIds\":[\"wifi\"]}"))
                .andExpect(status().isOk());

        mvc.perform(get("/internal/fanpages/places-by-amenities").param("amenityIds", "wifi"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.placeIds.length()").value(2));

        mvc.perform(get("/internal/fanpages/places-by-amenities").param("amenityIds", "wifi,parking"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.placeIds.length()").value(1))
                .andExpect(jsonPath("$.placeIds[0]").value("place-a"));

        // Second PUT with overlapping amenityIds (["wifi","parking"] -> ["wifi","delivery"]) must flush delete cleanly
        CurrentUserContext.setForTests("owner-a", List.of("USER"));
        mvc.perform(put("/api/pages/fp-a/place-profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"galleryImageIds\":[\"img-a\"],\"amenityIds\":[\"wifi\",\"delivery\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.amenityIds.length()").value(2));

        mvc.perform(get("/internal/fanpages/places-by-amenities").param("amenityIds", "wifi,parking"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.placeIds.length()").value(0));

        mvc.perform(get("/internal/fanpages/places-by-amenities").param("amenityIds", "wifi,delivery"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.placeIds.length()").value(1))
                .andExpect(jsonPath("$.placeIds[0]").value("place-a"));

        mvc.perform(get("/internal/fanpages/places-by-amenities").param("amenityIds", "unknown-amenity"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        String twentyOne = java.util.stream.IntStream.rangeClosed(1, 21)
                .mapToObj(i -> "amenity-" + i)
                .collect(java.util.stream.Collectors.joining(","));
        mvc.perform(get("/internal/fanpages/places-by-amenities").param("amenityIds", twentyOne))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        // Revoking fp-b and verifying replacement fp-b-new for place-b must replace prior place_id profile cleanly
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            Fanpage oldB = fanpageRepo.findById("fp-b").orElseThrow();
            oldB.setVerified(false);
            oldB.setOfficialPlaceId(null);
            fanpageRepo.save(oldB);
        });
        seedFanpage("fp-b-new", "Cafe Branch B Reverified", "owner-b2", "place-b", true);
        CurrentUserContext.setForTests("owner-b2", List.of("USER"));
        mvc.perform(put("/api/pages/fp-b-new/place-profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amenityIds\":[\"wifi\",\"takeaway\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fanpageId").value("fp-b-new"))
                .andExpect(jsonPath("$.data.placeId").value("place-b"));
    }
}
