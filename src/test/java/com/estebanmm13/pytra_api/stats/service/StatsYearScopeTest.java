package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.diary.repository.DiaryEntryGameRepository;
import com.estebanmm13.pytra_api.diary.repository.GamePlayedDay;
import com.estebanmm13.pytra_api.diary.repository.OnlineDiaryYearGameHours;
import com.estebanmm13.pytra_api.error.InvalidRequestException;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.experiences.repository.GameRunTotals;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRepository;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRow;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GameGenreRow;
import com.estebanmm13.pytra_api.games.repository.GameLabel;
import com.estebanmm13.pytra_api.games.repository.GameReleaseRow;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.games.repository.GameSagaRow;
import com.estebanmm13.pytra_api.games.repository.SagaRepository;
import com.estebanmm13.pytra_api.platforms.TestPlatforms;
import com.estebanmm13.pytra_api.stats.dto.ActivityStatsDto;
import com.estebanmm13.pytra_api.stats.dto.DeveloperStatsDto;
import com.estebanmm13.pytra_api.stats.dto.GameRankingsDto;
import com.estebanmm13.pytra_api.stats.dto.GenreStatDto;
import com.estebanmm13.pytra_api.stats.dto.ReleaseEraStatsDto;
import com.estebanmm13.pytra_api.stats.dto.SagaStatDto;
import com.estebanmm13.pytra_api.stats.repository.YearNoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The year filter of the collection and ranking stats: with a year, only the games played in it, with that
 * year's hours (runs and online diary hours) and the ratings of the runs ending in it; without one, all time.
 */
class StatsYearScopeTest {

    private static final Long USER_ID = 4L;
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);
    private static final Clock CLOCK = Clock.fixed(TODAY.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC);

    private final GameRepository gameRepository = mock(GameRepository.class);
    private final ExperienceRepository experienceRepository = mock(ExperienceRepository.class);
    private final DiaryEntryGameRepository diaryEntryGameRepository = mock(DiaryEntryGameRepository.class);
    private final OnlinePlaytimeRepository onlinePlaytimeRepository = mock(OnlinePlaytimeRepository.class);
    private final StatsServiceImpl stats = new StatsServiceImpl(gameRepository, mock(SagaRepository.class),
            experienceRepository, onlinePlaytimeRepository, mock(YearNoteRepository.class),
            diaryEntryGameRepository, CLOCK);
    private final StatsInsightsServiceImpl insights = new StatsInsightsServiceImpl(
            diaryEntryGameRepository, experienceRepository, onlinePlaytimeRepository, gameRepository, CLOCK);

    /** Zelda (game 10): 20 h rated 9 in 2025, then a 10 h replay rated 8 in 2026. */
    private final Experience zelda2025 = run(1L, 10L, LocalDate.of(2025, 2, 1), LocalDate.of(2025, 2, 10), 20.0, "9");
    private final Experience zelda2026 = run(2L, 10L, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 5), 10.0, "8");
    /** Destiny (game 20): 5 h rated 6 in 2024 only. */
    private final Experience destiny2024 = run(3L, 20L, LocalDate.of(2024, 5, 1), LocalDate.of(2024, 5, 2), 5.0, "6");

    private static Experience run(Long id, Long gameId, LocalDate start, LocalDate end, double hours, String rating) {
        return Experience.builder().id(id).userId(USER_ID).gameId(gameId).runLabel("Run " + id)
                .status(ExperienceStatus.COMPLETADO).rating(new BigDecimal(rating)).hours(hours)
                .startDate(start).endDate(end)
                .platform(TestPlatforms.PS5).platinum(false).fullCompletion(false).replay(false).build();
    }

    @BeforeEach
    void setUp() {
        // Game 30 (Dota) is online only: 40 h all time, 4 h of them in the 2026 diary and 36 h in 2024.
        when(experienceRepository.findStatsRunsByUserId(USER_ID)).thenReturn(List.of(zelda2025, zelda2026, destiny2024));
        when(experienceRepository.sumHoursGroupedByGameId(USER_ID)).thenReturn(List.of(
                new Object[]{10L, 30.0}, new Object[]{20L, 5.0}));
        when(experienceRepository.totalsGroupedByGameId(USER_ID)).thenReturn(List.of(
                new GameRunTotals(10L, 30.0, new BigDecimal("17"), 2L),
                new GameRunTotals(20L, 5.0, new BigDecimal("6"), 1L)));
        when(onlinePlaytimeRepository.sumTotalHoursGroupedByGameId(USER_ID)).thenReturn(List.<Object[]>of(
                new Object[]{30L, 40.0}));
        when(onlinePlaytimeRepository.findRowsByUserId(USER_ID)).thenReturn(List.of(
                new OnlinePlaytimeRow(30L, 40.0, null)));
        when(diaryEntryGameRepository.sumCountedOnlineHoursByYearAndGame(USER_ID)).thenReturn(List.of(
                new OnlineDiaryYearGameHours(2026, 30L, new BigDecimal("4")),
                new OnlineDiaryYearGameHours(2024, 30L, new BigDecimal("36"))));
        when(diaryEntryGameRepository.findPlayedDaysByUserId(USER_ID)).thenReturn(List.of(
                new GamePlayedDay(10L, LocalDate.of(2025, 2, 1)),
                new GamePlayedDay(10L, LocalDate.of(2026, 3, 1)),
                new GamePlayedDay(10L, LocalDate.of(2026, 3, 2))));
        when(gameRepository.findSagaRowsByUserIdAndReviewStatus(USER_ID, ReviewStatus.CONFIRMED)).thenReturn(List.of(
                new GameSagaRow(10L, 1L, "Zelda"), new GameSagaRow(20L, 2L, "Destiny"), new GameSagaRow(30L, null, null)));
        when(gameRepository.findGenreRowsByUserIdAndReviewStatus(USER_ID, ReviewStatus.CONFIRMED)).thenReturn(List.of(
                new GameGenreRow(10L, 100L, "RPG"), new GameGenreRow(20L, 200L, "Shooter"),
                new GameGenreRow(30L, 300L, "MOBA")));
        when(gameRepository.findReleaseRowsByUserIdAndReviewStatus(USER_ID, ReviewStatus.CONFIRMED)).thenReturn(List.of(
                new GameReleaseRow(10L, "Nintendo", "Nintendo", LocalDate.of(2017, 3, 3)),
                new GameReleaseRow(20L, "Bungie", "Sony", LocalDate.of(2014, 9, 9)),
                new GameReleaseRow(30L, "Valve", "Valve", LocalDate.of(2013, 7, 9))));
        when(gameRepository.findLabelsByUserId(USER_ID)).thenReturn(List.of(
                new GameLabel(10L, "Zelda", null), new GameLabel(20L, "Destiny", null), new GameLabel(30L, "Dota", null)));
    }

    @Test
    void sagasWithoutAYearKeepEveryGameAndItsTotalHours() {
        assertThat(stats.getBySaga(USER_ID, null))
                .extracting(SagaStatDto::getSagaName, SagaStatDto::getGameCount, SagaStatDto::getTotalHours)
                .containsExactly(tuple("Sin saga", 1L, 40.0), tuple("Zelda", 1L, 30.0), tuple("Destiny", 1L, 5.0));
    }

    @Test
    void sagasOfAYearListTheGamesPlayedInItWithThatYearsHours() {
        assertThat(stats.getBySaga(USER_ID, 2026))
                .extracting(SagaStatDto::getSagaName, SagaStatDto::getGameCount, SagaStatDto::getTotalHours)
                .containsExactly(tuple("Zelda", 1L, 10.0), tuple("Sin saga", 1L, 4.0));
    }

    @Test
    void genresWithoutAYearKeepEveryGameAndItsTotalHours() {
        assertThat(stats.getByGenre(USER_ID, null))
                .extracting(GenreStatDto::getGenreName, GenreStatDto::getGameCount, GenreStatDto::getTotalHours)
                .containsExactly(tuple("MOBA", 1L, 40.0), tuple("RPG", 1L, 30.0), tuple("Shooter", 1L, 5.0));
    }

    @Test
    void genresOfAYearListTheGamesPlayedInItWithThatYearsHours() {
        assertThat(stats.getByGenre(USER_ID, 2024))
                .extracting(GenreStatDto::getGenreName, GenreStatDto::getGameCount, GenreStatDto::getTotalHours)
                .containsExactly(tuple("MOBA", 1L, 36.0), tuple("Shooter", 1L, 5.0));
    }

    @Test
    void developersWithoutAYearUseAllTimeHoursAndRatings() {
        DeveloperStatsDto developers = insights.getDevelopers(USER_ID, 10, 1, null);

        assertThat(developers.topByHours())
                .extracting(DeveloperStatsDto.DeveloperStat::developer, DeveloperStatsDto.DeveloperStat::hours,
                        DeveloperStatsDto.DeveloperStat::averageRating)
                .containsExactly(tuple("Valve", 40.0, null), tuple("Nintendo", 30.0, new BigDecimal("8.5")),
                        tuple("Bungie", 5.0, new BigDecimal("6")));
    }

    @Test
    void developersOfAYearUseThatYearsHoursAndTheRatingsOfTheRunsEndingInIt() {
        DeveloperStatsDto developers = insights.getDevelopers(USER_ID, 10, 1, 2026);

        assertThat(developers.topByHours())
                .extracting(DeveloperStatsDto.DeveloperStat::developer, DeveloperStatsDto.DeveloperStat::hours,
                        DeveloperStatsDto.DeveloperStat::averageRating)
                .containsExactly(tuple("Nintendo", 10.0, new BigDecimal("8")), tuple("Valve", 4.0, null));
        assertThat(developers.topByRating()).extracting(DeveloperStatsDto.DeveloperStat::developer)
                .containsExactly("Nintendo");
    }

    @Test
    void publishersOfAYearListOnlyTheGamesPlayedInIt() {
        assertThat(insights.getPublishers(USER_ID, 0, 1, 2024).topByHours())
                .extracting(DeveloperStatsDto.DeveloperStat::developer, DeveloperStatsDto.DeveloperStat::hours)
                .containsExactly(tuple("Valve", 36.0), tuple("Sony", 5.0));
        assertThat(insights.getPublishers(USER_ID, 0, 1, null).topByHours())
                .extracting(DeveloperStatsDto.DeveloperStat::developer)
                .containsExactly("Valve", "Nintendo", "Sony");
    }

    @Test
    void releaseErasOfAYearGroupTheGamesPlayedInIt() {
        ReleaseEraStatsDto allTime = insights.getReleaseEras(USER_ID, null);
        ReleaseEraStatsDto y2026 = insights.getReleaseEras(USER_ID, 2026);

        assertThat(allTime.byYear()).extracting(ReleaseEraStatsDto.YearStat::year)
                .containsExactly(2013, 2014, 2017);
        assertThat(y2026.byDecade())
                .extracting(ReleaseEraStatsDto.DecadeStat::decade, ReleaseEraStatsDto.DecadeStat::gameCount,
                        ReleaseEraStatsDto.DecadeStat::hours)
                .containsExactly(tuple(2010, 2L, 14.0));
        assertThat(y2026.byYear()).extracting(ReleaseEraStatsDto.YearStat::year, ReleaseEraStatsDto.YearStat::hours)
                .containsExactly(tuple(2013, 4.0), tuple(2017, 10.0));
    }

    @Test
    void gameRankingsWithoutAYearStayAllTime() {
        GameRankingsDto rankings = insights.getGameRankings(USER_ID, 10, null);

        assertThat(rankings.mostReplayed())
                .extracting(GameRankingsDto.ReplayedGame::gameId, GameRankingsDto.ReplayedGame::runCount,
                        GameRankingsDto.ReplayedGame::hours)
                .containsExactly(tuple(10L, 2L, 30.0));
        assertThat(rankings.longestRuns()).extracting(GameRankingsDto.LongRun::experienceId)
                .containsExactly(1L, 2L, 3L);
        assertThat(rankings.shortGems()).isEmpty();
        assertThat(rankings.mostDaysPlayed())
                .extracting(GameRankingsDto.DaysPlayedGame::gameId, GameRankingsDto.DaysPlayedGame::days)
                .containsExactly(tuple(10L, 3L));
    }

    @Test
    void gameRankingsOfAYearUseTheRunsAndDaysPlayedInIt() {
        GameRankingsDto rankings = insights.getGameRankings(USER_ID, 10, 2026);

        assertThat(rankings.mostReplayed())
                .extracting(GameRankingsDto.ReplayedGame::gameId, GameRankingsDto.ReplayedGame::runCount,
                        GameRankingsDto.ReplayedGame::hours)
                .containsExactly(tuple(10L, 2L, 10.0));
        assertThat(rankings.longestRuns())
                .extracting(GameRankingsDto.LongRun::experienceId, GameRankingsDto.LongRun::hours)
                .containsExactly(tuple(2L, 10.0));
        assertThat(rankings.shortGems())
                .extracting(GameRankingsDto.ShortGem::gameId, GameRankingsDto.ShortGem::rating,
                        GameRankingsDto.ShortGem::hours)
                .containsExactly(tuple(10L, new BigDecimal("8.00"), 10.0));
        assertThat(rankings.mostDaysPlayed())
                .extracting(GameRankingsDto.DaysPlayedGame::gameId, GameRankingsDto.DaysPlayedGame::days)
                .containsExactly(tuple(10L, 2L));
        // Destiny was not played in 2026: no replays of it there.
        assertThat(insights.getGameRankings(USER_ID, 10, 2024).mostReplayed()).isEmpty();
    }

    @Test
    void anOutOfRangeYearIsRejected() {
        assertThatThrownBy(() -> stats.getBySaga(USER_ID, 1969)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> stats.getByGenre(USER_ID, 1969)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> insights.getDevelopers(USER_ID, 10, 1, 1969)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> insights.getPublishers(USER_ID, 10, 1, 1969)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> insights.getReleaseEras(USER_ID, 1969)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> insights.getGameRankings(USER_ID, 10, 1969)).isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void activityOfAYearCoversItsWholeCalendar() {
        ActivityStatsDto activity = insights.getActivity(USER_ID, 2025);

        assertThat(activity.year()).isEqualTo(2025);
        assertThat(activity.from()).isEqualTo(LocalDate.of(2025, 1, 1));
        assertThat(activity.to()).isEqualTo(LocalDate.of(2025, 12, 31));
        verify(diaryEntryGameRepository).sumHoursByDay(USER_ID, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31));
    }

    @Test
    void activityOfTheLastTwelveMonthsRunsFromTheMonth11MonthsAgoToToday() {
        ActivityStatsDto activity = insights.getLastTwelveMonthsActivity(USER_ID);

        assertThat(activity.year()).isEqualTo(2026);
        assertThat(activity.from()).isEqualTo(LocalDate.of(2025, 12, 1));
        assertThat(activity.to()).isEqualTo(TODAY);
        verify(diaryEntryGameRepository).sumHoursByDay(USER_ID, LocalDate.of(2025, 12, 1), TODAY);
    }
}
