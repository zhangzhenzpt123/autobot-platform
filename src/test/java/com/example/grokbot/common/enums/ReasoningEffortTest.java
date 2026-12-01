package com.example.grokbot.common.enums;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.grokbot.common.error.InvalidRequestException;
import org.junit.jupiter.api.Test;

class ReasoningEffortTest {

    @Test
    void parsesSupportedLevelsAndDefaultsToHigh() {
        assertThat(ReasoningEffort.parse(null)).isEqualTo(ReasoningEffort.HIGH);
        assertThat(ReasoningEffort.parse("")).isEqualTo(ReasoningEffort.HIGH);
        assertThat(ReasoningEffort.parse("high")).isEqualTo(ReasoningEffort.HIGH);
        assertThat(ReasoningEffort.parse("HeIgHt")).isEqualTo(ReasoningEffort.HIGH);
        assertThat(ReasoningEffort.parse("minimal")).isEqualTo(ReasoningEffort.MINIMAL);
        assertThat(ReasoningEffort.parse("low")).isEqualTo(ReasoningEffort.LOW);
        assertThat(ReasoningEffort.parse("med")).isEqualTo(ReasoningEffort.MEDIUM);
        assertThat(ReasoningEffort.parse("max")).isEqualTo(ReasoningEffort.MAX);
    }

    @Test
    void toleratesTheCommonHeigthTypo() {
        assertThat(ReasoningEffort.parse("heigth")).isEqualTo(ReasoningEffort.HIGH);
    }

    @Test
    void rejectsUnknownValuesForHttpRequests() {
        assertThatThrownBy(() -> ReasoningEffort.parse("extreme"))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("reasoningEffort");
    }

    @Test
    void lenientParseFallsBackToDefault() {
        assertThat(ReasoningEffort.from("extreme")).isEqualTo(ReasoningEffort.HIGH);
        assertThat(ReasoningEffort.from(null)).isEqualTo(ReasoningEffort.HIGH);
    }

    @Test
    void mapsDeepSeekWireValuesToHighOrMax() {
        assertThat(ReasoningEffort.MINIMAL.wire("deepseek")).isEqualTo("high");
        assertThat(ReasoningEffort.LOW.wire("deepseek")).isEqualTo("high");
        assertThat(ReasoningEffort.MEDIUM.wire("deepseek")).isEqualTo("high");
        assertThat(ReasoningEffort.HIGH.wire("deepseek")).isEqualTo("high");
        assertThat(ReasoningEffort.MAX.wire("deepseek")).isEqualTo("max");
        assertThat(ReasoningEffort.MEDIUM.wire("openai")).isEqualTo("medium");
        assertThat(ReasoningEffort.MAX.wire(null)).isEqualTo("max");
    }
}
