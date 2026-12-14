package com.estebanmm13.pytra_api.stats;

import com.estebanmm13.pytra_api.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The all-time runs list ({@code GET /stats/runs}): order, pages, total and the user's own runs only. */
class RunListIntegrationTests extends AbstractIntegrationTest {

    private String auth;
    private Long gameId;

    @BeforeEach
    void createRuns() throws Exception {
        auth = bearer(createVerifiedUser("runlist"));
        gameId = createGameVia(auth, "Runs Game", "");
        createExperienceVia(auth, gameId, run("Old", "COMPLETADO", 8, 10.0, null, "2020-01-10", "2020-02-01", ""));
        createExperienceVia(auth, gameId, run("New", "EN_CURSO", null, 3.0, null, "2025-05-01", null, ""));
        // No start: its end places it.
        createExperienceVia(auth, gameId, run("Ended", "ABANDONADO", 5, 2.0, null, null, "2023-06-01", ""));
        // No dates at all: always last.
        createExperienceVia(auth, gameId, run("Undated", "COMPLETADO", 9, 4.0, 2019, null, null, ", \"platinum\": true"));
        // Another user's run never shows.
        String other = bearer(createVerifiedUser("runlist-other"));
        createExperienceVia(other, createGameVia(other, "Other Game", ""), run("Theirs", "COMPLETADO", 7, 1.0, null, "2024-01-01", null, ""));
    }

    @Test
    void listsTheRunsNewestFirstWithTheUndatedLastAndTheirRowFields() throws Exception {
        performAs(auth, get("/api/v1/stats/runs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.items[*].runLabel", contains("New", "Ended", "Old", "Undated")))
                .andExpect(jsonPath("$.items[0].gameId").value(gameId))
                .andExpect(jsonPath("$.items[0].gameName").value("Runs Game"))
                .andExpect(jsonPath("$.items[0].status").value("EN_CURSO"))
                .andExpect(jsonPath("$.items[0].startDate").value("2025-05-01"))
                .andExpect(jsonPath("$.items[2].rating").value(8.0))
                .andExpect(jsonPath("$.items[2].hours").value(10.0))
                .andExpect(jsonPath("$.items[3].platinum").value(true))
                .andExpect(jsonPath("$.items[3].year").value(2019))
                .andExpect(jsonPath("$.items[0].experienceId").isNumber());
    }

    @Test
    void servesOnePageAtATimeInEitherOrder() throws Exception {
        performAs(auth, get("/api/v1/stats/runs").param("size", "2").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4))
                .andExpect(jsonPath("$.items[*].runLabel", contains("Old", "Undated")));
        performAs(auth, get("/api/v1/stats/runs").param("size", "3").param("order", "oldest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].runLabel", contains("Old", "Ended", "New")));
        performAs(auth, get("/api/v1/stats/runs").param("page", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)))
                .andExpect(jsonPath("$.total").value(4));
    }

    @Test
    void clampsThePageSizeAndRejectsAnUnknownOrder() throws Exception {
        performAs(auth, get("/api/v1/stats/runs").param("size", "500").param("page", "-3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(50))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.items", hasSize(4)));
        performAs(auth, get("/api/v1/stats/runs").param("order", "rating"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("INVALID_STATS_ORDER"));
    }
}
