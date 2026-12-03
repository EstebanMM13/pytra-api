package com.estebanmm13.pytra_api.games;

import com.estebanmm13.pytra_api.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A DLC is a game with a base game (parentGameId): its own data, its hours folded into the base game's rankings. */
class DlcGamesIntegrationTests extends AbstractIntegrationTest {

    private static final String GAME_JSON = """
            {"name": "%s", "category": "SINGLEPLAYER"%s}""";

    private String auth;

    @BeforeEach
    void setUp() {
        auth = bearer(createVerifiedUser("dlc"));
    }

    @Test
    void aDlcAnswersItsBaseGameOnCreateDetailAndList() throws Exception {
        Long base = createGameVia(auth, "Outer Wilds", "");

        Long dlc = readId(performAs(auth, post("/api/v1/games"),
                GAME_JSON.formatted("Echoes of the Eye", ", \"parentGameId\": " + base))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parentGameId").value(base))
                .andExpect(jsonPath("$.parentGameName").value("Outer Wilds"))
                .andReturn());

        performAs(auth, get("/api/v1/games/{id}", dlc))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parentGameId").value(base))
                .andExpect(jsonPath("$.parentGameName").value("Outer Wilds"));
        // Standalone games keep answering without a base game.
        performAs(auth, get("/api/v1/games/{id}", base))
                .andExpect(jsonPath("$.parentGameId").doesNotExist())
                .andExpect(jsonPath("$.parentGameName").doesNotExist());
        performAs(auth, get("/api/v1/games"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + dlc + ")].parentGameId", contains(base.intValue())))
                .andExpect(jsonPath("$[?(@.id == " + dlc + ")].parentGameName", contains("Outer Wilds")));
    }

    @Test
    void anExistingGameBecomesADlcByEditingItAndAnUpdateWithoutTheFieldClearsIt() throws Exception {
        Long base = createGameVia(auth, "God of War Ragnarok", "");
        Long dlc = createGameVia(auth, "Valhalla", "");

        performAs(auth, put("/api/v1/games/{id}", dlc), GAME_JSON.formatted("Valhalla", ", \"parentGameId\": " + base))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parentGameId").value(base))
                .andExpect(jsonPath("$.parentGameName").value("God of War Ragnarok"));

        performAs(auth, put("/api/v1/games/{id}", dlc), GAME_JSON.formatted("Valhalla", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parentGameId").doesNotExist());
    }

    @Test
    void invalidNestingIsABadRequest() throws Exception {
        Long base = createGameVia(auth, "Hollow Knight Silksong", "");
        Long dlc = createGameVia(auth, "Silksong DLC", ", \"parentGameId\": " + base);
        Long other = createGameVia(auth, "Hades", "");

        // A DLC of a DLC.
        performAs(auth, post("/api/v1/games"), GAME_JSON.formatted("Nested", ", \"parentGameId\": " + dlc))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("INVALID_PARENT_GAME"))
                .andExpect(jsonPath("$.fieldErrors.parentGameId").value("PARENT_IS_DLC"));
        // A game with DLCs cannot become a DLC.
        performAs(auth, put("/api/v1/games/{id}", base),
                GAME_JSON.formatted("Hollow Knight Silksong", ", \"parentGameId\": " + other))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.parentGameId").value("GAME_HAS_DLCS"));
        // Its own base game.
        performAs(auth, put("/api/v1/games/{id}", other), GAME_JSON.formatted("Hades", ", \"parentGameId\": " + other))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.parentGameId").value("PARENT_IS_SELF"));
        // A missing base game is a plain 404, like a missing saga.
        performAs(auth, post("/api/v1/games"), GAME_JSON.formatted("Orphan", ", \"parentGameId\": 999999999"))
                .andExpect(status().isNotFound());
    }

    @Test
    void deletingTheBaseGameKeepsItsDlcAsAStandaloneGame() throws Exception {
        Long base = createGameVia(auth, "Elden Ring", "");
        Long dlc = createGameVia(auth, "Shadow of the Erdtree", ", \"parentGameId\": " + base);

        performAs(auth, delete("/api/v1/games/{id}", base)).andExpect(status().isNoContent());

        performAs(auth, get("/api/v1/games/{id}", dlc))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Shadow of the Erdtree"))
                .andExpect(jsonPath("$.parentGameId").doesNotExist());
    }

    @Test
    void mostPlayedFoldsTheDlcHoursIntoItsBaseGameAndTotalsStayTheSame() throws Exception {
        Long base = createGameVia(auth, "Outer Wilds", "");
        Long dlc = createGameVia(auth, "Echoes of the Eye", ", \"parentGameId\": " + base);
        Long other = createGameVia(auth, "Celeste", "");
        createExperienceVia(auth, base, run("Run", "EN_CURSO", null, 10.0, 2024, null, null, ""));
        createExperienceVia(auth, dlc, run("Run", "EN_CURSO", null, 6.0, 2024, null, null, ""));
        createExperienceVia(auth, other, run("Run", "EN_CURSO", null, 12.0, 2024, null, null, ""));

        performAs(auth, get("/api/v1/stats/most-played/singleplayer"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].gameName", contains("Outer Wilds", "Celeste")))
                .andExpect(jsonPath("$[0].totalHours").value(16.0));
        // Hours still count in the totals; the DLC is not counted as a game of its own.
        performAs(auth, get("/api/v1/stats/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalGames").value(2))
                .andExpect(jsonPath("$.totalSingleplayerHours").value(28.0));
        // Year highlights fold the DLC the same way.
        performAs(auth, get("/api/v1/stats/years/2024"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mostPlayed[*].gameName", contains("Outer Wilds", "Celeste")))
                .andExpect(jsonPath("$.mostPlayed[0].totalHours").value(16.0));
    }
}
