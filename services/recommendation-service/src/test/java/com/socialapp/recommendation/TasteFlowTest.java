package com.socialapp.recommendation;

import com.socialapp.recommendation.analysis.AspectCanonicalizer;
import com.socialapp.recommendation.client.PostTasteClient;
import com.socialapp.recommendation.client.ReviewTasteInput;
import com.socialapp.recommendation.client.ReviewTasteInput.AttributeAnswer;
import com.socialapp.recommendation.client.ReviewTasteInput.Review;
import com.socialapp.recommendation.client.ReviewTasteInput.SelectionRate;
import com.socialapp.recommendation.repository.CanonicalAspectRepository;
import com.socialapp.recommendation.repository.ReviewAnalysisRepository;
import com.socialapp.recommendation.support.FakeAspectExtractor;
import com.socialapp.recommendation.support.FakeEmbeddingProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End to end through the HTTP layer with the real Flyway schema (H2), the real services and the fake AI provider.
 * post-service is a mock: this service must only ever READ from it.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:taste;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "eureka.client.enabled=false",
        "spring.cloud.discovery.enabled=false"})
@AutoConfigureMockMvc
class TasteFlowTest {

    private static final String USER = "user-secret-id";
    private static final String MUSIC_REVIEW = "Nhạc to quá, không học được, nhưng cà phê ngon";

    @TestConfiguration
    static class FakeAi {
        @Bean @Primary FakeAspectExtractor fakeExtractor() { return new FakeAspectExtractor(); }
        @Bean @Primary FakeEmbeddingProvider fakeEmbeddings() { return new FakeEmbeddingProvider(); }
    }

    @Autowired MockMvc mvc;
    @Autowired FakeAspectExtractor extractor;
    @Autowired FakeEmbeddingProvider embeddings;
    @Autowired JdbcTemplate jdbc;
    @Autowired ReviewAnalysisRepository analyses;
    @Autowired AspectCanonicalizer canonicalizer;
    @Autowired CanonicalAspectRepository canonicalAspects;
    @MockBean PostTasteClient postService;

    @BeforeEach
    void reset() {
        extractor.reset();
        embeddings.reset();
        jdbc.update("delete from analysis_claim");
        jdbc.update("delete from user_aspect_override");
        jdbc.update("delete from user_taste_vector");
        jdbc.update("delete from review_aspect");
        jdbc.update("delete from review_analysis");
        jdbc.update("delete from canonical_aspect");
        extractor.script(MUSIC_REVIEW, """
                {"aspects":[
                 {"aspect":"yên tĩnh","attributeId":"quiet-space","sentiment":-0.8,"evidence":"Nhạc to quá, không học được"},
                 {"aspect":"đồ uống","attributeId":"drink-quality","sentiment":0.8,"evidence":"cà phê ngon"},
                 {"aspect":"nhạc","attributeId":null,"sentiment":-0.7,"evidence":"Nhạc to quá"}]}""");
    }

    private static final List<SelectionRate> RATES = List.of(
            new SelectionRate("quiet-space", "Không gian yên tĩnh", "cafe", 40, 100),
            new SelectionRate("drink-quality", "Chất lượng đồ uống", "cafe", 60, 100));

    private static Review review(String id, String content, int daysAgo, int quietScore) {
        return new Review(id, "place-1", "cafe", "Cà phê", content, Instant.now().minus(daysAgo, ChronoUnit.DAYS), 1,
                List.of(new AttributeAnswer("quiet-space", "Không gian yên tĩnh", quietScore, new BigDecimal("4.0"))));
    }

    private void postServiceReturns(Review... reviews) {
        when(postService.tasteInput(USER)).thenReturn(new ReviewTasteInput(List.of(reviews), RATES));
    }

    private org.springframework.test.web.servlet.ResultActions getTaste(String user) throws Exception {
        return mvc.perform(get("/api/recommendations/me/taste").header("X-User-Id", user));
    }

    @Test
    void userWithoutReviewsGetsAnEmptyProfile() throws Exception {
        postServiceReturns();

        getTaste(USER).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalReviews").value(0))
                .andExpect(jsonPath("$.data.aspects").isEmpty())
                .andExpect(jsonPath("$.data.categoryMix").isEmpty())
                .andExpect(jsonPath("$.data.aiConfigured").value(true));
        assertThat(extractor.calls()).isZero();
    }

    @Test
    void requestWithoutGatewayIdentityIsUnauthorized() throws Exception {
        mvc.perform(get("/api/recommendations/me/taste")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/recommendations/me/taste/aspects/quiet-space")
                .contentType(MediaType.APPLICATION_JSON).content("{\"hidden\":true}")).andExpect(status().isUnauthorized());
    }

    @Test
    void reviewIsReadAsOfficialAndFreeAspectsWithEvidence() throws Exception {
        postServiceReturns(review("r1", MUSIC_REVIEW, 1, 2));

        getTaste(USER).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.analyzedReviews").value(1))
                .andExpect(jsonPath("$.data.categoryMix[0].label").value("Cà phê"))
                .andExpect(jsonPath("$.data.aspects[?(@.key=='quiet-space')].official").value(true))
                .andExpect(jsonPath("$.data.aspects[?(@.key=='quiet-space')].sentiment").value(org.hamcrest.Matchers.contains(
                        org.hamcrest.Matchers.lessThan(0.0))))
                .andExpect(jsonPath("$.data.aspects[?(@.key=='quiet-space')].strictness").value(org.hamcrest.Matchers.contains(
                        org.hamcrest.Matchers.lessThan(0.0))))
                .andExpect(jsonPath("$.data.aspects[?(@.key=='quiet-space')].evidence[0]")
                        .value("Nhạc to quá, không học được"))
                .andExpect(jsonPath("$.data.aspects[?(@.key=='drink-quality')].sentiment").value(org.hamcrest.Matchers.contains(
                        org.hamcrest.Matchers.greaterThan(0.0))))
                .andExpect(jsonPath("$.data.aspects[?(@.label=='nhạc')].official").value(false))
                .andExpect(jsonPath("$.data.aspects[?(@.label=='nhạc')].evidence[0]").value("Nhạc to quá"));
    }

    @Test
    void unchangedReviewIsNotAnalysedTwiceButAnEditedOneIs() throws Exception {
        postServiceReturns(review("r1", MUSIC_REVIEW, 1, 2));
        getTaste(USER).andExpect(status().isOk());
        getTaste(USER).andExpect(status().isOk());
        assertThat(extractor.calls()).isEqualTo(1);

        String edited = MUSIC_REVIEW + ", ổ cắm ít";
        postServiceReturns(review("r1", edited, 1, 2));
        getTaste(USER).andExpect(status().isOk());

        assertThat(extractor.calls()).isEqualTo(2);
        assertThat(extractor.receivedContents()).containsExactly(MUSIC_REVIEW, edited);
        assertThat(analyses.count()).isEqualTo(1); // the edit replaced the old analysis
    }

    @Test
    void hidingAnAspectIsPersistedAndOnlyForThatUser() throws Exception {
        postServiceReturns(review("r1", MUSIC_REVIEW, 1, 2));
        when(postService.tasteInput("other-user")).thenReturn(new ReviewTasteInput(
                List.of(review("r2", MUSIC_REVIEW, 1, 2)), RATES));
        getTaste(USER).andExpect(jsonPath("$.data.aspects[?(@.key=='quiet-space')]").isNotEmpty());

        mvc.perform(put("/api/recommendations/me/taste/aspects/quiet-space").header("X-User-Id", USER)
                .contentType(MediaType.APPLICATION_JSON).content("{\"hidden\":true}")).andExpect(status().isOk());

        getTaste(USER).andExpect(jsonPath("$.data.aspects[?(@.key=='quiet-space')]").isEmpty());
        getTaste("other-user").andExpect(jsonPath("$.data.aspects[?(@.key=='quiet-space')]").isNotEmpty());

        mvc.perform(put("/api/recommendations/me/taste/aspects/quiet-space").header("X-User-Id", USER)
                .contentType(MediaType.APPLICATION_JSON).content("{\"hidden\":false}")).andExpect(status().isOk());
        getTaste(USER).andExpect(jsonPath("$.data.aspects[?(@.key=='quiet-space')]").isNotEmpty());
    }

    @Test
    void correctionRequestsAreValidated() throws Exception {
        mvc.perform(put("/api/recommendations/me/taste/aspects/no-such-aspect").header("X-User-Id", USER)
                .contentType(MediaType.APPLICATION_JSON).content("{\"hidden\":true}")).andExpect(status().isNotFound());
        mvc.perform(put("/api/recommendations/me/taste/aspects/quiet-space").header("X-User-Id", USER)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
    }

    @Test
    void withoutAiKeyNothingNewIsAnalysedAndNothingIsInvented() throws Exception {
        extractor.setConfigured(false);
        postServiceReturns(review("r1", MUSIC_REVIEW, 1, 2));

        getTaste(USER).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aiConfigured").value(false))
                .andExpect(jsonPath("$.data.analyzedReviews").value(0))
                // Only what the user really rated (a real attribute answer) appears: no AI opinion, no free aspect.
                .andExpect(jsonPath("$.data.aspects.length()").value(1))
                .andExpect(jsonPath("$.data.aspects[0].key").value("quiet-space"))
                .andExpect(jsonPath("$.data.aspects[0].sentiment").doesNotExist())
                .andExpect(jsonPath("$.data.aspects[0].evidence").isEmpty());
        assertThat(extractor.calls()).isZero();
        assertThat(analyses.count()).isZero();
    }

    @Test
    void storedAnalysesStillCountWhenAiIsLaterUnavailable() throws Exception {
        postServiceReturns(review("r1", MUSIC_REVIEW, 1, 2));
        getTaste(USER).andExpect(status().isOk());

        extractor.setConfigured(false);
        getTaste(USER).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aiConfigured").value(false))
                .andExpect(jsonPath("$.data.analyzedReviews").value(1))
                .andExpect(jsonPath("$.data.aspects[?(@.label=='nhạc')]").isNotEmpty());
        assertThat(extractor.calls()).isEqualTo(1);
    }

    @Test
    void postServiceFailureIsAClear503() throws Exception {
        when(postService.tasteInput(USER)).thenThrow(new IllegalStateException("connection refused"));

        getTaste(USER).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("thử lại")));
    }

    @Test
    void onlyReviewTextAndLabelsReachTheAiProviderAndPostServiceIsOnlyRead() throws Exception {
        postServiceReturns(review("r1", MUSIC_REVIEW, 1, 2));

        getTaste(USER).andExpect(status().isOk());

        assertThat(extractor.receivedContents()).containsExactly(MUSIC_REVIEW);
        assertThat(embeddings.receivedTexts()).isNotEmpty().allSatisfy(text -> {
            assertThat(text).doesNotContain(USER);
            assertThat(text).isIn(MUSIC_REVIEW, "nhạc");
        });
        verify(postService).tasteInput(USER);
        org.mockito.Mockito.verifyNoMoreInteractions(postService); // the Feign client only has a read method
    }

    @Test
    void similarFreeLabelsAreMergedIntoOneCanonicalAspect() throws Exception {
        embeddings.script("ổ cắm", 1, 0, 0);
        embeddings.script("ổ điện", 0.97, 0.1, 0);   // cosine ~0.995 >= 0.85
        embeddings.script("nhạc", 0, 1, 0);          // unrelated: stays its own aspect
        extractor.script("Chỗ này ổ cắm nhiều", "{\"aspects\":[{\"aspect\":\"ổ cắm\",\"sentiment\":0.8,\"evidence\":\"ổ cắm nhiều\"}]}");
        extractor.script("Ổ điện đầy đủ", "{\"aspects\":[{\"aspect\":\"ổ điện\",\"sentiment\":0.6,\"evidence\":\"Ổ điện đầy đủ\"}]}");
        postServiceReturns(review("r1", "Chỗ này ổ cắm nhiều", 1, 4), review("r2", "Ổ điện đầy đủ", 2, 4));

        getTaste(USER).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aspects[?(@.label=='ổ cắm')].evidence.length()").value(org.hamcrest.Matchers.contains(2)))
                .andExpect(jsonPath("$.data.aspects[?(@.label=='ổ điện')]").isEmpty());
        assertThat(canonicalAspects.findByOfficialAttributeIdIsNull()).hasSize(1);
    }

    @Test
    void twoConcurrentRequestsAnalyseEachReviewOnceAndCreateNoDuplicateAspects() throws Exception {
        extractor.setDelayMillis(300);
        String first = "Nhạc to quá, không học được";
        String second = "Chỗ này nhạc ồn thật";
        extractor.script(first, "{\"aspects\":[{\"aspect\":\"Nhạc\",\"sentiment\":-0.7,\"evidence\":\"Nhạc to quá\"}]}");
        extractor.script(second, "{\"aspects\":[{\"aspect\":\" nhạc \",\"sentiment\":-0.6,\"evidence\":\"nhạc ồn\"}]}");
        postServiceReturns(review("r1", first, 1, 2), review("r2", second, 2, 2));

        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<String>> requests = new java.util.ArrayList<>();
        for (int i = 0; i < 2; i++) {
            requests.add(pool.submit(() -> {
                start.await();
                var response = getTaste(USER).andReturn().getResponse();
                return response.getStatus() + " " + response.getContentAsString();
            }));
        }
        start.countDown();
        for (var request : requests) {
            assertThat(request.get(30, java.util.concurrent.TimeUnit.SECONDS)).startsWith("200 ");
        }
        pool.shutdown();

        assertThat(extractor.calls()).isEqualTo(2); // once per review, not once per request
        assertThat(canonicalAspects.findByOfficialAttributeIdIsNull()).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from analysis_claim", Integer.class)).isZero();
        // A later read sees both reviews analysed and one "nhạc" aspect backed by both.
        getTaste(USER).andExpect(jsonPath("$.data.analyzedReviews").value(2))
                .andExpect(jsonPath("$.data.aspects[?(@.official==false)].supportingReviews")
                        .value(org.hamcrest.Matchers.contains(2)));
    }

    @Test
    void sameLabelWithDifferentCaseOrSpacingIsOneCanonicalAspect() {
        String key = canonicalizer.freeKey("Nhạc");

        assertThat(canonicalizer.freeKey(" nhạc ")).isEqualTo(key);
        assertThat(canonicalizer.freeKey("NHẠC  ")).isEqualTo(key);
        assertThat(canonicalAspects.findByOfficialAttributeIdIsNull()).hasSize(1);
    }

    @Test
    void creatingTheSameOfficialAspectConcurrentlyDoesNotThrow() throws Exception {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<String>> calls = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            calls.add(pool.submit(() -> {
                start.await();
                return canonicalizer.officialKey("drink-quality", "Chất lượng đồ uống");
            }));
        }
        start.countDown();
        for (var call : calls) {
            assertThat(call.get(30, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("drink-quality");
        }
        pool.shutdown();

        assertThat(canonicalAspects.count()).isEqualTo(1);
    }
}
