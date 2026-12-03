package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.diary.repository.DiaryEntryGameRepository;
import com.estebanmm13.pytra_api.diary.repository.GamePlayedDay;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.experiences.repository.GameRunTotals;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRepository;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRow;
import com.estebanmm13.pytra_api.games.model.GameCategory;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GameAddedRow;
import com.estebanmm13.pytra_api.games.repository.GameLabel;
import com.estebanmm13.pytra_api.games.repository.GameParentRow;
import com.estebanmm13.pytra_api.games.repository.GameReleaseRow;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.stats.dto.GameRankingsDto;
import com.estebanmm13.pytra_api.stats.dto.TopRatedGameDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The game rankings of the stats "Games" screen, with mocked whole-user queries. */
class StatsGameRankingsTest {

    private static final Long USER_ID = 7L;
    /** Game 9 exists but is a pending import (not CONFIRMED): it never appears in a ranking. */
    private static final Long UNCONFIRMED = 9L;

    private final DiaryEntryGameRepository diaryEntryGameRepository = mock(DiaryEntryGameRepository.class);
    private final ExperienceRepository experienceRepository = mock(ExperienceRepository.class);
    private final OnlinePlaytimeRepository onlinePlaytimeRepository = mock(OnlinePlaytimeRepository.class);
    private final GameRepository gameRepository = mock(GameRepository.class);
    private final StatsInsightsServiceImpl service = new StatsInsightsServiceImpl(
            diaryEntryGameRepository, experienceRepository, onlinePlaytimeRepository, gameRepository,
            Clock.fixed(LocalDate.of(2026, 11, 1).atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC));

    private final AtomicLong ids = new AtomicLong();
    private final List<Experience> runs = new ArrayList<>();
    private final List<GameRunTotals> runTotals = new ArrayList<>();
    private final List<OnlinePlaytimeRow> onlineRows = new ArrayList<>();
    private final List<GamePlayedDay> diaryDays = new ArrayList<>();
    private final List<GameAddedRow> addedRows = new ArrayList<>();

    @BeforeEach
    void stubQueries() {
        when(gameRepository.findReleaseRowsByUserIdAndReviewStatus(USER_ID, ReviewStatus.CONFIRMED)).thenReturn(List.of(
                new GameReleaseRow(1L, null, null, null), new GameReleaseRow(2L, null, null, null),
                new GameReleaseRow(3L, null, null, null), new GameReleaseRow(4L, null, null, null)));
        when(gameRepository.findLabelsByUserId(USER_ID)).thenReturn(List.of(
                new GameLabel(1L, "Alpha", null), new GameLabel(2L, "Bravo", null),
                new GameLabel(3L, "Charlie", null), new GameLabel(4L, "Delta", null),
                new GameLabel(UNCONFIRMED, "Imported", null)));
        when(experienceRepository.findAllByUserId(USER_ID)).thenReturn(runs);
        when(experienceRepository.totalsGroupedByGameId(USER_ID)).thenReturn(runTotals);
        when(onlinePlaytimeRepository.findRowsByUserId(USER_ID)).thenReturn(onlineRows);
        when(diaryEntryGameRepository.findPlayedDaysByUserId(USER_ID)).thenReturn(diaryDays);
        // The CONFIRMED games 1-4, single player unless a test says otherwise.
        for (long game = 1; game <= 4; game++) {
            addedRows.add(new GameAddedRow(game, GameCategory.SINGLEPLAYER, LocalDateTime.of(2026, 1, 1, 0, 0), false));
        }
        when(gameRepository.findAddedRowsByUserIdAndReviewStatus(USER_ID, ReviewStatus.CONFIRMED)).thenReturn(addedRows);
    }

    private Experience run(Long gameId, ExperienceStatus status, double hours) {
        Experience run = Experience.builder()
                .id(ids.incrementAndGet()).userId(USER_ID).gameId(gameId).runLabel("run " + ids.get())
                .status(status).hours(hours).platinum(false).fullCompletion(false).replay(false)
                .createdAt(LocalDateTime.of(2026, 1, 1, 0, 0))
                .build();
        runs.add(run);
        return run;
    }

    // ---------------------------------------------------------------- most replayed

    @Test
    void mostReplayedRanksGamesWithTwoOrMoreRuns() {
        run(1L, ExperienceStatus.COMPLETADO, 10);
        run(1L, ExperienceStatus.COMPLETADO, 12);
        run(2L, ExperienceStatus.COMPLETADO, 5);
        run(2L, ExperienceStatus.ABANDONADO, 2);
        run(2L, ExperienceStatus.EN_CURSO, 1);
        // A single run: not a replayed game.
        run(3L, ExperienceStatus.COMPLETADO, 40);
        // Same run count as game 1 but fewer hours: after it.
        run(4L, ExperienceStatus.COMPLETADO, 3);
        run(4L, ExperienceStatus.COMPLETADO, 3);
        run(UNCONFIRMED, ExperienceStatus.COMPLETADO, 1);
        run(UNCONFIRMED, ExperienceStatus.COMPLETADO, 1);
        run(UNCONFIRMED, ExperienceStatus.COMPLETADO, 1);

        GameRankingsDto rankings = service.getGameRankings(USER_ID, 50);

        assertThat(rankings.mostReplayed())
                .extracting(GameRankingsDto.ReplayedGame::gameName, GameRankingsDto.ReplayedGame::runCount,
                        GameRankingsDto.ReplayedGame::hours)
                .containsExactly(tuple("Bravo", 3L, 8.0), tuple("Alpha", 2L, 22.0), tuple("Delta", 2L, 6.0));
    }

    // ---------------------------------------------------------------- longest runs

    @Test
    void longestRunsRankSingleRunsByTheirOwnHours() {
        Experience long1 = run(1L, ExperienceStatus.COMPLETADO, 120);
        Experience tieFirst = run(2L, ExperienceStatus.ABANDONADO, 30);
        Experience tieSecond = run(1L, ExperienceStatus.EN_CURSO, 30);
        run(4L, ExperienceStatus.COMPLETADO, 0);
        run(UNCONFIRMED, ExperienceStatus.COMPLETADO, 500);

        GameRankingsDto rankings = service.getGameRankings(USER_ID, 50);

        assertThat(rankings.longestRuns())
                .extracting(GameRankingsDto.LongRun::experienceId, GameRankingsDto.LongRun::gameName,
                        GameRankingsDto.LongRun::runLabel, GameRankingsDto.LongRun::hours)
                .containsExactly(
                        tuple(long1.getId(), "Alpha", long1.getRunLabel(), 120.0),
                        tuple(tieFirst.getId(), "Bravo", tieFirst.getRunLabel(), 30.0),
                        tuple(tieSecond.getId(), "Alpha", tieSecond.getRunLabel(), 30.0));
    }

    // ---------------------------------------------------------------- short gems

    @Test
    void shortGemsAreHighlyRatedGamesWithFewHours() {
        // Alpha: 9.5 over 12 h. Bravo: 8 (mean of 7 and 9) over 10 h run + 5 h online = 15 h, the limit.
        runTotals.add(new GameRunTotals(1L, 12.0, new BigDecimal("9.5"), 1L));
        runTotals.add(new GameRunTotals(2L, 10.0, new BigDecimal("7"), 1L));
        onlineRows.add(new OnlinePlaytimeRow(2L, 5.0, new BigDecimal("9")));
        // Charlie: rated 9 but 15.5 h. Delta: 7.99 is under the bar.
        runTotals.add(new GameRunTotals(3L, 15.5, new BigDecimal("9"), 1L));
        runTotals.add(new GameRunTotals(4L, 3.0, new BigDecimal("7.99"), 1L));
        runTotals.add(new GameRunTotals(UNCONFIRMED, 1.0, new BigDecimal("10"), 1L));

        GameRankingsDto rankings = service.getGameRankings(USER_ID, 50);

        assertThat(rankings.shortGems())
                .extracting(GameRankingsDto.ShortGem::gameName, GameRankingsDto.ShortGem::rating,
                        GameRankingsDto.ShortGem::hours)
                .containsExactly(tuple("Alpha", new BigDecimal("9.50"), 12.0), tuple("Bravo", new BigDecimal("8.00"), 15.0));
    }

    // ---------------------------------------------------------------- top rated games

    @Test
    void topRatedGamesAverageEveryRatedRunAndTheOnlineRatingOncePerGame() {
        // Alpha: two runs, 9 and 7 -> 8 over 30 h. Bravo: run 9.5 and online 8.5 -> 9 over 15 h.
        runTotals.add(new GameRunTotals(1L, 30.0, new BigDecimal("16"), 2L));
        runTotals.add(new GameRunTotals(2L, 10.0, new BigDecimal("9.5"), 1L));
        onlineRows.add(new OnlinePlaytimeRow(2L, 5.0, new BigDecimal("8.5")));
        // Charlie: only an online rating. Delta: nothing rated. Imported games never rank.
        onlineRows.add(new OnlinePlaytimeRow(3L, 20.0, new BigDecimal("10")));
        runTotals.add(new GameRunTotals(4L, 5.0, null, 0L));
        runTotals.add(new GameRunTotals(UNCONFIRMED, 1.0, new BigDecimal("10"), 1L));

        assertThat(service.getTopRatedGames(USER_ID, 50))
                .extracting(TopRatedGameDto::gameName, TopRatedGameDto::rating, TopRatedGameDto::ratedCount,
                        TopRatedGameDto::hours)
                .containsExactly(
                        tuple("Charlie", new BigDecimal("10.00"), 1L, 20.0),
                        tuple("Bravo", new BigDecimal("9.00"), 2L, 15.0),
                        tuple("Alpha", new BigDecimal("8.00"), 2L, 30.0));
        assertThat(service.getTopRatedGames(USER_ID, 2)).extracting(TopRatedGameDto::gameName)
                .containsExactly("Charlie", "Bravo");
    }

    @Test
    void shortGemsLeaveOutGamesWithoutHours() {
        runTotals.add(new GameRunTotals(1L, 0.0, new BigDecimal("10"), 1L));

        assertThat(service.getGameRankings(USER_ID, 50).shortGems()).isEmpty();
    }

    // ---------------------------------------------------------------- most days played

    @Test
    void mostDaysPlayedRanksGamesByDistinctDiaryDays() {
        playedDays(1L, 4);
        playedDays(3L, 9);
        playedDays(2L, 4);
        playedDays(UNCONFIRMED, 30);

        GameRankingsDto rankings = service.getGameRankings(USER_ID, 50);

        assertThat(rankings.mostDaysPlayed())
                .extracting(GameRankingsDto.DaysPlayedGame::gameName, GameRankingsDto.DaysPlayedGame::days)
                .containsExactly(tuple("Charlie", 9L), tuple("Alpha", 4L), tuple("Bravo", 4L));
    }

    // ---------------------------------------------------------------- longest pending

    @Test
    void longestPendingListsBacklogGamesAndSingleplayerGamesWithoutRunsOldestFirst() {
        // The library's "Pendientes" tab: games in the backlog (with or without runs), or with no runs at all
        // unless the game is online. They wait since the game was added.
        run(1L, ExperienceStatus.COMPLETADO, 20);
        run(3L, ExperienceStatus.COMPLETADO, 5);
        addedRows.clear();
        addedRows.add(new GameAddedRow(1L, GameCategory.SINGLEPLAYER, LocalDateTime.of(2025, 5, 1, 0, 0), true));
        addedRows.add(new GameAddedRow(2L, GameCategory.SINGLEPLAYER, LocalDateTime.of(2024, 1, 1, 0, 0), false));
        // Same date as game 2 (estimated rows share one): the lower id goes first.
        addedRows.add(new GameAddedRow(4L, GameCategory.HYBRID, LocalDateTime.of(2024, 1, 1, 0, 0), true));
        // Has a run and is not in the backlog; online games without runs are tracked by online playtime.
        addedRows.add(new GameAddedRow(3L, GameCategory.SINGLEPLAYER, LocalDateTime.of(2019, 1, 1, 0, 0), false));
        addedRows.add(new GameAddedRow(5L, GameCategory.ONLINE, LocalDateTime.of(2019, 1, 1, 0, 0), false));

        GameRankingsDto rankings = service.getGameRankings(USER_ID, 50);

        assertThat(rankings.longestPending())
                .extracting(GameRankingsDto.PendingGame::gameId, GameRankingsDto.PendingGame::experienceId,
                        GameRankingsDto.PendingGame::runLabel, GameRankingsDto.PendingGame::pendingSince)
                .containsExactly(
                        tuple(2L, null, null, LocalDateTime.of(2024, 1, 1, 0, 0)),
                        tuple(4L, null, null, LocalDateTime.of(2024, 1, 1, 0, 0)),
                        tuple(1L, null, null, LocalDateTime.of(2025, 5, 1, 0, 0)));
    }

    // ---------------------------------------------------------------- DLCs

    /** Delta (4) is a DLC of Alpha (1). */
    private void deltaIsADlcOfAlpha() {
        when(gameRepository.findParentRowsByUserId(USER_ID)).thenReturn(List.of(new GameParentRow(4L, 1L)));
    }

    @Test
    void topRatedGamesAddTheDlcHoursToItsBaseGameButKeepTheBaseGameRating() {
        deltaIsADlcOfAlpha();
        runTotals.add(new GameRunTotals(1L, 12.0, new BigDecimal("8"), 1L));
        runTotals.add(new GameRunTotals(4L, 3.0, new BigDecimal("10"), 1L));

        assertThat(service.getTopRatedGames(USER_ID, 50))
                .extracting(TopRatedGameDto::gameName, TopRatedGameDto::rating, TopRatedGameDto::ratedCount,
                        TopRatedGameDto::hours)
                .containsExactly(tuple("Alpha", new BigDecimal("8.00"), 1L, 15.0));
    }

    @Test
    void gameRankingsNeverListADlcAsAGameOfItsOwn() {
        deltaIsADlcOfAlpha();
        run(4L, ExperienceStatus.COMPLETADO, 3);
        run(4L, ExperienceStatus.COMPLETADO, 4);
        run(1L, ExperienceStatus.COMPLETADO, 5);
        run(1L, ExperienceStatus.COMPLETADO, 6);
        playedDays(4L, 9);
        playedDays(1L, 2);
        runTotals.add(new GameRunTotals(1L, 11.0, new BigDecimal("9"), 2L));
        runTotals.add(new GameRunTotals(4L, 7.0, new BigDecimal("9"), 2L));
        addedRows.replaceAll(row -> new GameAddedRow(row.gameId(), row.category(), row.createdAt(), true));

        GameRankingsDto rankings = service.getGameRankings(USER_ID, 50);

        assertThat(rankings.mostReplayed()).extracting(GameRankingsDto.ReplayedGame::gameName).containsExactly("Alpha");
        assertThat(rankings.mostDaysPlayed()).extracting(GameRankingsDto.DaysPlayedGame::gameName).containsExactly("Alpha");
        assertThat(rankings.longestPending()).extracting(GameRankingsDto.PendingGame::gameId)
                .containsExactly(1L, 2L, 3L);
        // Alpha with its DLC: 18 h, over the short gem cap of 15.
        assertThat(rankings.shortGems()).isEmpty();
        // The longest runs list runs, not games: the DLC's runs stay in it.
        assertThat(rankings.longestRuns()).extracting(GameRankingsDto.LongRun::gameName)
                .containsExactly("Alpha", "Alpha", "Delta", "Delta");
    }

    @Test
    void aDlcsDiaryDaysCountForItsBaseGameOncePerDay() {
        deltaIsADlcOfAlpha();
        LocalDate first = LocalDate.of(2026, 1, 1);
        diaryDays.add(new GamePlayedDay(1L, first));
        diaryDays.add(new GamePlayedDay(1L, first.plusDays(1)));
        // Same day as Alpha's second one: one day played, not two.
        diaryDays.add(new GamePlayedDay(4L, first.plusDays(1)));
        diaryDays.add(new GamePlayedDay(4L, first.plusDays(2)));
        playedDays(3L, 2);

        GameRankingsDto rankings = service.getGameRankings(USER_ID, 50);

        assertThat(rankings.mostDaysPlayed())
                .extracting(GameRankingsDto.DaysPlayedGame::gameName, GameRankingsDto.DaysPlayedGame::days)
                .containsExactly(tuple("Alpha", 3L), tuple("Charlie", 2L));
    }

    /** {@code count} distinct diary days of {@code gameId}. */
    private void playedDays(long gameId, long count) {
        for (int day = 0; day < count; day++) {
            diaryDays.add(new GamePlayedDay(gameId, LocalDate.of(2026, 1, 1).plusDays(day)));
        }
    }

    // ---------------------------------------------------------------- limit

    @Test
    void everyListIsCappedAtTheClampedLimit() {
        for (long game = 1; game <= 4; game++) {
            run(game, ExperienceStatus.COMPLETADO, 10 + game);
            run(game, ExperienceStatus.COMPLETADO, 1);
            playedDays(game, game);
            runTotals.add(new GameRunTotals(game, 5.0, new BigDecimal("9"), 1L));
        }

        addedRows.replaceAll(row -> new GameAddedRow(row.gameId(), row.category(), row.createdAt(), true));

        GameRankingsDto two = service.getGameRankings(USER_ID, 2);
        assertThat(two.mostReplayed()).hasSize(2);
        assertThat(two.longestRuns()).hasSize(2);
        assertThat(two.shortGems()).hasSize(2);
        assertThat(two.mostDaysPlayed()).hasSize(2);
        assertThat(two.longestPending()).hasSize(2);

        // Below 1 means 1, like the other stats lists.
        assertThat(service.getGameRankings(USER_ID, 0).mostDaysPlayed()).hasSize(1);
    }
}
