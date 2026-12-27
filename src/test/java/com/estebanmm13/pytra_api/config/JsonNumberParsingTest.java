package com.estebanmm13.pytra_api.config;

import com.estebanmm13.pytra_api.experiences.dto.experience.ExperienceRequestDto;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * GHSA-p6pp-m3f8-5c89: jackson-core before 3.1.7 takes quadratic time on a long run of digits sent as
 * a string that turns out not to be an integer (40,000 of them took about 13 s), so one request could keep a CPU busy. Guards the managed version.
 */
class JsonNumberParsingTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void aHugeNumberInAStringDoesNotBurnCpu() {
        String digits = "1".repeat(40_000) + "x";
        for (String field : new String[]{"hours", "rating"}) {
            assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
                try {
                    mapper.readValue("{\"" + field + "\": \"" + digits + "\"}", ExperienceRequestDto.class);
                } catch (JacksonException e) {
                    // Refusing it is as good as parsing it: only the time matters.
                }
            }, field);
        }
    }
}
