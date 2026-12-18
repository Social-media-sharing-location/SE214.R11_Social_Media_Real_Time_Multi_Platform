package com.socialapp.post.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.socialapp.common.dto.ApiResponse;
import com.socialapp.common.enums.Privacy;
import com.socialapp.common.exception.ServiceUnavailableException;
import com.socialapp.common.security.CurrentUserContext;
import com.socialapp.post.client.FanpageAuthorizationClient;
import com.socialapp.post.client.PostAccountClient;
import com.socialapp.post.client.PostMediaClient;
import com.socialapp.post.client.PostRelationshipClient;
import com.socialapp.post.client.UserServiceClient;
import com.socialapp.post.dto.CreatePostRequest;
import com.socialapp.post.entity.Post;
import com.socialapp.post.repository.FanpageReviewReplyRepository;
import com.socialapp.post.repository.PlaceChangeRepository;
import com.socialapp.post.repository.PlaceLinkedPostRepository;
import com.socialapp.post.repository.PlaceScoreRepository;
import com.socialapp.post.repository.PostRepository;
import feign.FeignException;
import feign.Request;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.common.CompositeCustomizer;
import io.github.resilience4j.common.circuitbreaker.configuration.CircuitBreakerConfigCustomizer;
import io.github.resilience4j.common.timelimiter.configuration.TimeLimiterConfigCustomizer;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerProperties;
import io.github.resilience4j.springboot3.timelimiter.autoconfigure.TimeLimiterProperties;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.github.resilience4j.timelimiter.TimeLimiterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.client.circuitbreaker.NoFallbackAvailableException;
import org.springframework.cloud.openfeign.FeignClientProperties;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PostDownstreamResilienceTest {

    @AfterEach
    void clearContext() {
        CurrentUserContext.clearForTests();
    }

    @Test
    void openFeignAndDefaultTimeLimiterCoverAllClientsWhilePreservingFanpageAmenitiesContract() throws Exception {
        var loaded = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
        var propertySources = new MutablePropertySources();
        loaded.forEach(propertySources::addLast);
        var binder = new Binder(ConfigurationPropertySources.from(propertySources));

        FeignClientProperties feignProps = binder.bind("spring.cloud.openfeign.client", FeignClientProperties.class)
                .get();
        var defaultFeign = feignProps.getConfig().get("default");
        var amenitiesFeign = feignProps.getConfig().get("fanpageAmenitiesClient");
        assertThat(defaultFeign).isNotNull();
        assertThat(defaultFeign.getConnectTimeout()).isEqualTo(3000);
        assertThat(defaultFeign.getReadTimeout()).isEqualTo(10000);
        assertThat(amenitiesFeign).isNotNull();
        assertThat(amenitiesFeign.getReadTimeout()).isEqualTo(3000);

        TimeLimiterProperties tlProps = binder.bind("resilience4j.timelimiter", TimeLimiterProperties.class)
                .orElseGet(TimeLimiterProperties::new);
        var tlCustomizer = new CompositeCustomizer<TimeLimiterConfigCustomizer>(List.of());
        Map<String, TimeLimiterConfig> tlConfigs = new LinkedHashMap<>();
        tlProps.getConfigs().forEach((name, props) ->
                tlConfigs.put(name, tlProps.createTimeLimiterConfig(name, props, tlCustomizer)));
        TimeLimiterRegistry tlRegistry = TimeLimiterRegistry.of(tlConfigs);

        assertThat(tlRegistry.getDefaultConfig().getTimeoutDuration())
                .isEqualTo(Duration.ofSeconds(11))
                .isGreaterThan(Duration.ofMillis(defaultFeign.getReadTimeout()));
        assertThat(tlRegistry.getConfiguration("fanpageAmenitiesClient"))
                .isPresent()
                .get()
                .satisfies(cfg -> assertThat(cfg.getTimeoutDuration()).isEqualTo(Duration.ofSeconds(4)));
    }

    @Test
    void placeLinkedPostAccessMapsRelationshipOutageTo503InsteadOf500() {
        var relationships = mock(PostRelationshipClient.class);
        when(relationships.get("author-1", "viewer-1"))
                .thenThrow(new NoFallbackAvailableException("No fallback available.", new RuntimeException("timeout")));
        var access = new PlaceLinkedPostAccess(relationships);

        assertThatThrownBy(() -> access.classify(
                Map.of("author_id", "author-1", "privacy", "PUBLIC", "post_type", "REVIEW"), "viewer-1"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, ex -> {
                    assertThat(ex.status()).isEqualTo(503);
                    assertThat(ex.code()).isEqualTo("SERVICE_UNAVAILABLE");
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    void postServiceMapsDownstreamFanpageAndRelationshipOutagesToServiceUnavailable() {
        var posts = mock(PostRepository.class);
        var kafka = (KafkaTemplate<String, Object>) mock(KafkaTemplate.class);
        var users = mock(UserServiceClient.class);
        var fanpages = mock(FanpageAuthorizationClient.class);
        var relationships = mock(PostRelationshipClient.class);
        var service = new PostService(posts, kafka, users, fanpages);
        ReflectionTestUtils.setField(service, "typedRelationships", relationships);

        CurrentUserContext.setForTests("user-1", List.of("USER"));
        when(fanpages.canManagePosts("page-1", "user-1"))
                .thenThrow(new NoFallbackAvailableException("No fallback available.", new RuntimeException("timeout")));
        assertThatThrownBy(() -> service.createPost(new CreatePostRequest(
                "hello", List.of(), Privacy.PUBLIC, null, "page-1", List.of(), List.of())))
                .isInstanceOf(ServiceUnavailableException.class);

        var review = Post.builder().id("post-1").authorId("author-1").privacy(Privacy.PUBLIC).build();
        when(posts.findById("post-1")).thenReturn(Optional.of(review));
        when(posts.isPlaceLinked("post-1")).thenReturn(true);
        when(posts.isUnpublished("post-1")).thenReturn(false);
        when(relationships.get("author-1", "user-1"))
                .thenThrow(new NoFallbackAvailableException("No fallback available.", new RuntimeException("timeout")));
        assertThatThrownBy(() -> service.commentAccess("post-1", "user-1"))
                .isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void accountVerificationMapsDownstreamOutageTo503AndAuthRejectionToNull() {
        var accounts = mock(PostAccountClient.class);
        var dummyReq = Request.create(Request.HttpMethod.GET, "/api/auth/me", Collections.emptyMap(), null, null, null);

        when(accounts.get("outage-user"))
                .thenThrow(new NoFallbackAvailableException("No fallback available.", new RuntimeException("timeout")));
        assertThatThrownBy(() -> AccountVerification.fetch(accounts, "outage-user"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, ex -> {
                    assertThat(ex.status()).isEqualTo(503);
                    assertThat(ex.code()).isEqualTo("SERVICE_UNAVAILABLE");
                });

        when(accounts.get("banned-user"))
                .thenThrow(new FeignException.Forbidden("403", dummyReq, null, null));
        assertThat(AccountVerification.fetch(accounts, "banned-user")).isNull();
    }

    @Test
    void defaultCircuitBreakerIgnoresClient4xxFeignExceptions() throws Exception {
        var loaded = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yml"));
        var propertySources = new MutablePropertySources();
        loaded.forEach(propertySources::addLast);
        var binder = new Binder(ConfigurationPropertySources.from(propertySources));

        CircuitBreakerProperties cbProps = binder.bind("resilience4j.circuitbreaker", CircuitBreakerProperties.class)
                .orElseGet(CircuitBreakerProperties::new);
        var cbCustomizer = new CompositeCustomizer<CircuitBreakerConfigCustomizer>(List.of());
        CircuitBreakerConfig defaultCb = cbProps.createCircuitBreakerConfig(
                "default", cbProps.getConfigs().get("default"), cbCustomizer);
        var req = Request.create(Request.HttpMethod.GET, "/api/test", Collections.emptyMap(), null, null, null);

        assertThat(defaultCb.getIgnoreExceptionPredicate().test(new FeignException.BadRequest("400", req, null, null))).isTrue();
        assertThat(defaultCb.getIgnoreExceptionPredicate().test(new FeignException.Unauthorized("401", req, null, null))).isTrue();
        assertThat(defaultCb.getIgnoreExceptionPredicate().test(new FeignException.Forbidden("403", req, null, null))).isTrue();
        assertThat(defaultCb.getIgnoreExceptionPredicate().test(new FeignException.NotFound("404", req, null, null))).isTrue();
        assertThat(defaultCb.getIgnoreExceptionPredicate().test(new FeignException.Conflict("409", req, null, null))).isTrue();
        assertThat(defaultCb.getIgnoreExceptionPredicate().test(new FeignException.InternalServerError("500", req, null, null))).isFalse();
    }

    @Test
    void placeLinkedPostServiceMapsMayReadAndMediaOutagesTo503() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();
        var postsRepo = mock(PlaceLinkedPostRepository.class);
        var mediaClient = mock(PostMediaClient.class);
        var accounts = mock(PostAccountClient.class);
        var relationships = mock(PostRelationshipClient.class);
        var service = new PlaceLinkedPostService(
                postsRepo, mediaClient, accounts, relationships, mapper,
                Clock.fixed(Instant.parse("2026-11-23T00:00:00Z"), ZoneOffset.UTC), mock(TransactionTemplate.class));

        CurrentUserContext.setForTests("actor", List.of("USER"));
        when(accounts.get("actor")).thenReturn(ApiResponse.success(new PostAccountClient.Account("actor", "ACTIVE")));
        when(postsRepo.replay(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        var otherShare = new HashMap<String, Object>();
        otherShare.put("id", "share-1");
        otherShare.put("post_type", "SHARE");
        otherShare.put("author_id", "other-author");
        otherShare.put("publish_status", "PUBLISHED");
        otherShare.put("place_id", "place-1");
        otherShare.put("privacy", "PUBLIC");
        otherShare.put("content", "hi");
        otherShare.put("edit_count", 0);
        otherShare.put("version", 1L);
        when(postsRepo.findForUpdate("share-1")).thenReturn(Optional.of(otherShare));
        when(relationships.get("other-author", "actor"))
                .thenThrow(new NoFallbackAvailableException("No fallback available.", new RuntimeException("timeout")));

        var patch = mapper.readTree("{\"expectedVersion\":1,\"content\":\"Updated\"}");
        assertThatThrownBy(() -> service.updateShare("share-1", patch, "k-mayread"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, ex -> {
                    assertThat(ex.status()).isEqualTo(503);
                    assertThat(ex.code()).isEqualTo("SERVICE_UNAVAILABLE");
                });

        otherShare.put("author_id", "actor");
        when(postsRepo.placeSnapshot("place-1")).thenReturn(Optional.of(Map.of(
                "id", "place-1", "record_status", "ACTIVE", "business_status", "ACTIVE", "primary_category_id", "cafe")));
        when(postsRepo.mediaUrls("share-1")).thenReturn(List.of());
        when(mediaClient.get("m-1"))
                .thenThrow(new NoFallbackAvailableException("No fallback available.", new RuntimeException("timeout")));

        var mediaPatch = mapper.readTree("{\"expectedVersion\":1,\"mediaIds\":[\"m-1\"]}");
        assertThatThrownBy(() -> service.updateShare("share-1", mediaPatch, "k-media"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, ex -> {
                    assertThat(ex.status()).isEqualTo(503);
                    assertThat(ex.code()).isEqualTo("SERVICE_UNAVAILABLE");
                });
    }

    @Test
    void fanpageReviewReplyAndPlaceChangeUnwrapWrapped404And409Causes() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();
        var req = Request.create(Request.HttpMethod.GET, "/internal/fanpages", Collections.emptyMap(), null, null, null);
        var clock = Clock.fixed(Instant.parse("2026-11-27T02:00:00Z"), ZoneOffset.UTC);

        // Wrapped 404 in FanpageReviewReplyService -> 403 PERMISSION_DENIED (not 503)
        var replyRepo = mock(FanpageReviewReplyRepository.class);
        var fanpages = mock(FanpageAuthorizationClient.class);
        var accounts = mock(PostAccountClient.class);
        var relationships = mock(PostRelationshipClient.class);
        when(accounts.get("mgr-1")).thenReturn(ApiResponse.success(new PostAccountClient.Account("mgr-1", "ACTIVE")));
        when(replyRepo.replay(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        when(replyRepo.findReviewWithPlace("rev-1")).thenReturn(Optional.of(Map.of(
                "id", "rev-1", "author_id", "author-1", "publish_status", "PUBLISHED",
                "place_id", "place-1", "record_status", "ACTIVE", "business_status", "ACTIVE")));
        when(fanpages.getPlaceAccess("fp-missing", "place-1", "mgr-1"))
                .thenThrow(new NoFallbackAvailableException("No fallback available.",
                        new FeignException.NotFound("404", req, null, null)));

        CurrentUserContext.setForTests("mgr-1", List.of("USER"));
        var replyService = new FanpageReviewReplyService(replyRepo, fanpages, accounts, relationships, mapper, clock);
        assertThatThrownBy(() -> replyService.createReply("rev-1", "{\"fanpageId\":\"fp-missing\",\"content\":\"Hi\"}",
                "k-404", null, null))
                .isInstanceOfSatisfying(PostPayloadFailure.class, ex -> {
                    assertThat(ex.status()).isEqualTo(403);
                    assertThat(ex.code()).isEqualTo("PERMISSION_DENIED");
                });

        // Wrapped 409 in PlaceChangeService.merge -> 409 FANPAGE_PLACE_CONFLICT (not 503)
        var changes = mock(PlaceChangeRepository.class);
        var postsRepo = mock(PlaceLinkedPostRepository.class);
        var scores = mock(PlaceScoreRepository.class);
        var txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(accounts.get("admin-1")).thenReturn(ApiResponse.success(
                new PostAccountClient.Account("admin-1", "ACTIVE", List.of("ADMIN"))));
        when(changes.replay(anyString(), anyString(), anyString())).thenReturn(Optional.empty());
        Map<String, Object> src = new HashMap<>(Map.of(
                "id", "p-src", "name", "A", "primary_category_id", "cafe",
                "address", "123 Main St", "record_status", "ACTIVE", "business_status", "ACTIVE"));
        Map<String, Object> dst = new HashMap<>(Map.of(
                "id", "p-dst", "name", "B", "primary_category_id", "cafe",
                "address", "123 Main St", "record_status", "ACTIVE", "business_status", "ACTIVE"));
        when(changes.lockPlaces("p-src", "p-dst")).thenReturn(List.of(src, dst));
        when(changes.mergeReferences(anyString(), anyString(), any())).thenReturn(Map.of("postsMoved", 0L));
        when(scores.publishedReviews(anyList())).thenReturn(Map.of());
        when(fanpages.mergeOfficialFanpage("p-src", "p-dst"))
                .thenThrow(new NoFallbackAvailableException("No fallback available.",
                        new FeignException.Conflict("409", req, null, null)));

        CurrentUserContext.setForTests("admin-1", List.of("ADMIN"));
        var changeService = new PlaceChangeService(changes, postsRepo, scores, accounts, fanpages, mapper, txManager, clock);
        var mergeBody = mapper.readTree("{\"targetPlaceId\":\"p-dst\",\"reason\":\"duplicate\"}");
        assertThatThrownBy(() -> changeService.merge("p-src", mergeBody, "k-merge-409"))
                .isInstanceOfSatisfying(PostPayloadFailure.class, ex -> {
                    assertThat(ex.status()).isEqualTo(409);
                    assertThat(ex.code()).isEqualTo("FANPAGE_PLACE_CONFLICT");
                });
    }
}
