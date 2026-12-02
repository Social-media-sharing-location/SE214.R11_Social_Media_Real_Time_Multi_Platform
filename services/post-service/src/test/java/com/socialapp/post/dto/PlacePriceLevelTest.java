package com.socialapp.post.dto;

import com.socialapp.common.exception.BadRequestException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlacePriceLevelTest {
    @Test
    void parsesValidPriceLevelsIgnoringCaseAndWhitespace() {
        assertThat(PlacePriceLevel.parse("budget")).isEqualTo(PlacePriceLevel.BUDGET);
        assertThat(PlacePriceLevel.parse("  MODERATE ")).isEqualTo(PlacePriceLevel.MODERATE);
        assertThat(PlacePriceLevel.parse("Upscale")).isEqualTo(PlacePriceLevel.UPSCALE);
        assertThat(PlacePriceLevel.parse("LUXURY")).isEqualTo(PlacePriceLevel.LUXURY);
    }

    @Test
    void rejectsNullBlankAndUnsupportedPriceLevels() {
        assertThatThrownBy(() -> PlacePriceLevel.parse(null))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Invalid priceLevel");
        assertThatThrownBy(() -> PlacePriceLevel.parse("   "))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Invalid priceLevel");
        assertThatThrownBy(() -> PlacePriceLevel.parse("CHEAP"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Unsupported priceLevel");
    }
}
