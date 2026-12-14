package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.Saga;
import com.estebanmm13.pytra_api.platforms.TestPlatforms;
import com.estebanmm13.pytra_api.stats.dto.MostPlayedGameDto;
import com.estebanmm13.pytra_api.stats.dto.RatedGameDto;
import com.estebanmm13.pytra_api.stats.dto.YearSagaStatDto;
import com.estebanmm13.pytra_api.stats.service.YearHighlightsCalculator.YearHighlights;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** Year highlights of a DLC: it is a game of its own, so it can be the GOTY and keeps its own hours. */
class YearHighlightsDlcTest {

    private static final int YEAR = 2024;
    private static final LocalDate IN_YEAR = LocalDate.of(YEAR, 5, 1);

    private final Map<Long, Game> games = new HashMap<>();
    private final List<Experience> runs = new ArrayList<>();
    private final Saga saga = Saga.builder().id(9L).name("Outer").build();

    @Test
    void aDlcIsRankedAsAGameOfItsOwn() {
        Game base = game(1L, "Outer Wilds", null);
        game(2L, "Echoes of the Eye", base);
        game(3L, "Celeste", null);
        run(1L, "9", 10.0);
        run(2L, "10", 8.0);
        run(3L, "8", 12.0);

        YearHighlights highlights = YearHighlightsCalculator.compute(YEAR, runs, games);

        assertThat(highlights.mostPlayed())
                .extracting(MostPlayedGameDto::getGameId, MostPlayedGameDto::getGameName, MostPlayedGameDto::getTotalHours)
                .containsExactly(tuple(3L, "Celeste", 12.0), tuple(1L, "Outer Wilds", 10.0),
                        tuple(2L, "Echoes of the Eye", 8.0));
        assertThat(highlights.topRated()).extracting(RatedGameDto::getGameId, game -> game.getAvgRating().doubleValue())
                .containsExactly(tuple(2L, 10.0), tuple(1L, 9.0), tuple(3L, 8.0));
        assertThat(highlights.goty().getGameId()).isEqualTo(2L);
        // The saga counts the base game and its DLC as two games.
        assertThat(highlights.topSagas()).extracting(YearSagaStatDto::getGameCount, YearSagaStatDto::getExperienceCount)
                .containsExactly(tuple(2L, 2L));
    }

    private Game game(Long id, String name, Game parent) {
        // Celeste (3) has no saga; the base game and its DLC share one.
        Game game = Game.builder().id(id).name(name).saga(id == 3L ? null : saga).genres(Set.of()).parentGame(parent)
                .build();
        games.put(id, game);
        return game;
    }

    private void run(Long gameId, String rating, double hours) {
        runs.add(Experience.builder().id((long) runs.size() + 1).gameId(gameId).runLabel("Run")
                .status(ExperienceStatus.COMPLETADO).rating(new BigDecimal(rating)).hours(hours)
                .endDate(IN_YEAR).year(YEAR).platform(TestPlatforms.PC).build());
    }
}
