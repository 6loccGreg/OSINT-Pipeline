package com.intelligence.normalization;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PlaceResolverCountryHintTest {

    @Test
    void resolvesIsoCodesAndEnglishCountryNames() {
        assertThat(PlaceResolver.countryCode("UA")).isEqualTo("UA");
        assertThat(PlaceResolver.countryCode("ua")).isEqualTo("UA");
        assertThat(PlaceResolver.countryCode("Ukraine")).isEqualTo("UA");
        assertThat(PlaceResolver.countryCode("Russia")).isEqualTo("RU");
        assertThat(PlaceResolver.countryCode("Russian Federation")).isEqualTo("RU");
        assertThat(PlaceResolver.countryCode("United States")).isEqualTo("US");
        assertThat(PlaceResolver.countryCode("USA")).isEqualTo("US");
        assertThat(PlaceResolver.countryCode("UK")).isEqualTo("GB");
        assertThat(PlaceResolver.countryCode("  ")).isNull();
        assertThat(PlaceResolver.countryCode(null)).isNull();
    }
}
