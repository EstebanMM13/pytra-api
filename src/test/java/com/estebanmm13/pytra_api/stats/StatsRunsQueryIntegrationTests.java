package com.estebanmm13.pytra_api.stats;

import com.estebanmm13.pytra_api.AbstractIntegrationTest;
import com.estebanmm13.pytra_api.auth.model.User;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.platforms.repository.PlatformRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The statistics read their runs without the texts, against the real database. */
class StatsRunsQueryIntegrationTests extends AbstractIntegrationTest {

    @Autowired
    private ExperienceRepository experienceRepository;
    @Autowired
    private PlatformRepository platformRepository;

    private User user;
    private Long gameId;

    @BeforeEach
    void createGame() throws Exception {
        user = createVerifiedUser("statsruns");
        gameId = readId(performAs(bearer(user), post("/api/v1/games"),
                "{\"name\": \"Replayed\", \"category\": \"SINGLEPLAYER\"}").andExpect(status().isCreated()).andReturn());
    }

    @Test
    void aStatsRunIsTheStoredRunWithoutItsTexts() {
        Experience stored = save("Rated", ExperienceStatus.COMPLETADO, new BigDecimal("8.50"), 2024);
        Experience unrated = save("Unrated", ExperienceStatus.EN_CURSO, null, 2025);
        stored = experienceRepository.findByIdAndUserId(stored.getId(), user.getId()).orElseThrow();

        List<Experience> rated = experienceRepository.findRatedStatsRunsByUserId(user.getId());
        assertThat(rated).hasSize(1);
        assertThat(rated.getFirst()).usingRecursiveComparison()
                .ignoringFields("summary", "pros", "cons", "notes").isEqualTo(stored);
        assertThat(rated.getFirst()).extracting(Experience::getSummary, Experience::getPros, Experience::getCons,
                Experience::getNotes).containsOnlyNulls();
        assertThat(experienceRepository.findStatsRunsByUserId(user.getId())).extracting(Experience::getId)
                .containsExactlyInAnyOrder(stored.getId(), unrated.getId());
        assertThat(experienceRepository.findStatsRunsByUserIdAndStatusIn(user.getId(),
                List.of(ExperienceStatus.EN_CURSO))).extracting(Experience::getId).containsExactly(unrated.getId());
    }

    @Test
    void theRankingsOfAYearFindTheRunsPlayedInIt() throws Exception {
        save("First", ExperienceStatus.COMPLETADO, null, 2023);
        save("Second", ExperienceStatus.COMPLETADO, null, 2024);

        performAs(bearer(user), get("/api/v1/stats/game-rankings").param("year", "2024"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mostReplayed.length()").value(1))
                .andExpect(jsonPath("$.mostReplayed[0].runCount").value(2))
                .andExpect(jsonPath("$.mostReplayed[0].hours").value(10.0))
                .andExpect(jsonPath("$.longestRuns.length()").value(1));
    }

    private Experience save(String label, ExperienceStatus status, BigDecimal rating, int year) {
        return experienceRepository.save(Experience.builder()
                .userId(user.getId()).gameId(gameId).runLabel(label).status(status).rating(rating).hours(10.0)
                .year(year).startDate(LocalDate.of(year, 3, 1)).endDate(LocalDate.of(year, 3, 10))
                .platform(platformRepository.findByLegacyCodeIgnoreCase("PC").orElseThrow())
                .platinum(true).fullCompletion(false).replay(true)
                .postgame(false).postgameEndDate(LocalDate.of(year, 4, 1))
                .summary("Summary").pros("Pros").cons("Cons").notes("Notes")
                .build());
    }
}
