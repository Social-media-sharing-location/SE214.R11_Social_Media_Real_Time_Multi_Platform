package com.socialapp.recommendation.analysis;

import com.socialapp.recommendation.ai.AiProviderException;
import com.socialapp.recommendation.ai.AttributeOption;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** AC2 (validation half): the server never trusts the model's JSON. */
class AspectResponseParserTest {

    static final String REVIEW = "Nhạc to quá, không học được, nhưng cà phê ngon";
    static final List<AttributeOption> CATALOG = List.of(
            new AttributeOption("quiet-space", "Không gian yên tĩnh"),
            new AttributeOption("drink-quality", "Chất lượng đồ uống"));

    private final AspectResponseParser parser = new AspectResponseParser();

    @Test
    void acceptsOfficialAndFreeAspectsWithRealEvidence() {
        String raw = """
                {"aspects":[
                  {"aspect":"yên tĩnh","attributeId":"quiet-space","sentiment":-0.8,"evidence":"Nhạc to quá, không học được"},
                  {"aspect":"cà phê","attributeId":"drink-quality","sentiment":0.8,"evidence":"cà phê ngon"},
                  {"aspect":"nhạc","attributeId":null,"sentiment":-0.7,"evidence":"Nhạc to quá"}]}""";

        List<ExtractedAspect> result = parser.parse(raw, REVIEW, CATALOG);

        assertThat(result).extracting(ExtractedAspect::attributeId).containsExactly("quiet-space", "drink-quality", null);
        assertThat(result).extracting(ExtractedAspect::label)
                .containsExactly("Không gian yên tĩnh", "Chất lượng đồ uống", "nhạc"); // official label = catalog name
        assertThat(result).allSatisfy(item -> assertThat(REVIEW).contains(item.evidence()));
    }

    @Test
    void rejectsReplyThatIsNotJson() {
        assertThatThrownBy(() -> parser.parse("not json at all", REVIEW, CATALOG)).isInstanceOf(AiProviderException.class);
    }

    @Test
    void rejectsReplyWithoutAspectsArray() {
        assertThatThrownBy(() -> parser.parse("{\"result\":[]}", REVIEW, CATALOG)).isInstanceOf(AiProviderException.class);
    }

    @Test
    void dropsItemsWhoseEvidenceIsNotInTheReview() {
        String raw = "{\"aspects\":[{\"aspect\":\"wifi\",\"sentiment\":0.5,\"evidence\":\"wifi mạnh\"},"
                + "{\"aspect\":\"nhạc\",\"sentiment\":-0.5,\"evidence\":\"Nhạc to quá\"}]}";

        assertThat(parser.parse(raw, REVIEW, CATALOG)).extracting(ExtractedAspect::label).containsExactly("nhạc");
    }

    @Test
    void clampsOutOfRangeSentiment() {
        String raw = "{\"aspects\":[{\"aspect\":\"nhạc\",\"sentiment\":5,\"evidence\":\"Nhạc to quá\"},"
                + "{\"aspect\":\"cà phê\",\"sentiment\":-3.2,\"evidence\":\"cà phê ngon\"}]}";

        assertThat(parser.parse(raw, REVIEW, CATALOG)).extracting(ExtractedAspect::sentiment).containsExactly(1.0, -1.0);
    }

    @Test
    void dropsItemsWithNonNumericSentiment() {
        String raw = "{\"aspects\":[{\"aspect\":\"nhạc\",\"sentiment\":\"very bad\",\"evidence\":\"Nhạc to quá\"}]}";

        assertThat(parser.parse(raw, REVIEW, CATALOG)).isEmpty();
    }

    @Test
    void unknownAttributeIdBecomesAFreeAspectNamedByItsLabel() {
        String raw = "{\"aspects\":[{\"aspect\":\"nhạc\",\"attributeId\":\"made-up-attribute\",\"sentiment\":-0.5,"
                + "\"evidence\":\"Nhạc to quá\"}]}";

        List<ExtractedAspect> result = parser.parse(raw, REVIEW, CATALOG);

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.attributeId()).isNull();
            assertThat(item.label()).isEqualTo("nhạc");
        });
    }

    @Test
    void keepsAtMostTenAspects() {
        StringBuilder raw = new StringBuilder("{\"aspects\":[");
        for (int i = 0; i < 15; i++) {
            raw.append(i == 0 ? "" : ",").append("{\"aspect\":\"a").append(i)
                    .append("\",\"sentiment\":0.1,\"evidence\":\"cà phê ngon\"}");
        }
        raw.append("]}");

        assertThat(parser.parse(raw.toString(), REVIEW, CATALOG)).hasSize(AspectResponseParser.MAX_ASPECTS);
    }
}
