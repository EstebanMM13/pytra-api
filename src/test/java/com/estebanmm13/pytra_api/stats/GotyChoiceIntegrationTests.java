package com.estebanmm13.pytra_api.stats;

import com.estebanmm13.pytra_api.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Picking the GOTY among the games tied on the year's best average ({@code PUT /stats/years/{year}/goty}). */
class GotyChoiceIntegrationTests extends AbstractIntegrationTest {

    private String auth;
    private Long shortNine;
    private Long longNine;
    private Long eight;

    @BeforeEach
    void createTie() throws Exception {
        auth = bearer(createVerifiedUser("goty"));
        shortNine = createGameVia(auth, "Short nine", "");
        longNine = createGameVia(auth, "Long nine", "");
        eight = createGameVia(auth, "Eight", "");
        createExperienceVia(auth, shortNine, run("A", "COMPLETADO", 9, 10.0, null, null, "2024-03-01", ""));
        createExperienceVia(auth, longNine, run("A", "COMPLETADO", 9, 40.0, null, null, "2024-05-01", ""));
        createExperienceVia(auth, eight, run("A", "COMPLETADO", 8, 90.0, null, null, "2024-06-01", ""));
    }

    @Test
    void aTieGoesToTheMostHoursAndListsTheOtherTiedGame() throws Exception {
        performAs(auth, get("/api/v1/stats/years/2024"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.goty.gameName").value("Long nine"))
                .andExpect(jsonPath("$.gotyTies[*].gameName", contains("Short nine")))
                .andExpect(jsonPath("$.gotyChosen").value(false));
    }

    @Test
    void picksATiedGameKeepsItAndGoesBackToTheAutomaticPickWithNull() throws Exception {
        performAs(auth, put("/api/v1/stats/years/2024/goty"), "{\"gameId\": " + shortNine + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.goty.gameId").value(shortNine))
                .andExpect(jsonPath("$.gotyChosen").value(true))
                .andExpect(jsonPath("$.gotyTies[*].gameName", contains("Long nine")));
        // Saved: the summary keeps it, and the year's note texts are untouched.
        performAs(auth, get("/api/v1/stats/years/2024"))
                .andExpect(jsonPath("$.goty.gameName").value("Short nine"))
                .andExpect(jsonPath("$.topRated[0].gameName").value("Short nine"))
                .andExpect(jsonPath("$.note.summary").doesNotExist());

        performAs(auth, put("/api/v1/stats/years/2024/goty"), "{\"gameId\": null}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.goty.gameName").value("Long nine"))
                .andExpect(jsonPath("$.gotyChosen").value(false));
    }

    @Test
    void rejectsAGameOutsideTheTie() throws Exception {
        performAs(auth, put("/api/v1/stats/years/2024/goty"), "{\"gameId\": " + eight + "}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("INVALID_GOTY_CHOICE"));
        performAs(auth, get("/api/v1/stats/years/2024"))
                .andExpect(jsonPath("$.goty.gameName").value("Long nine"))
                .andExpect(jsonPath("$.gotyTies", hasSize(1)));
    }

    @Test
    void aPickThatStopsTyingFallsBackToTheAutomaticGoty() throws Exception {
        performAs(auth, put("/api/v1/stats/years/2024/goty"), "{\"gameId\": " + shortNine + "}")
                .andExpect(status().isOk());
        createExperienceVia(auth, longNine, run("B", "COMPLETADO", 10, 5.0, null, null, "2024-08-01", ""));
        createExperienceVia(auth, longNine, run("C", "COMPLETADO", 10, 5.0, null, null, "2024-09-01", ""));
        performAs(auth, get("/api/v1/stats/years/2024"))
                .andExpect(jsonPath("$.goty.gameName").value("Long nine"))
                .andExpect(jsonPath("$.gotyChosen").value(false))
                .andExpect(jsonPath("$.gotyTies", hasSize(0)));
    }
}
