package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.config.AppTimeZone;
import com.estebanmm13.pytra_api.diary.repository.DiaryDayTotals;
import com.estebanmm13.pytra_api.diary.repository.DiaryEntryGameRepository;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.experiences.model.ExperiencePeriod;
import com.estebanmm13.pytra_api.experiences.model.OnlinePlaytime;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRepository;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.stats.dto.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

import static com.estebanmm13.pytra_api.stats.service.InsightMath.doubleOf;
import static com.estebanmm13.pytra_api.stats.service.InsightMath.hoursOf;

/**
 * Loads each breakdown with a few whole-user queries (runs, online playtimes, diary aggregates, projections)
 * and aggregates in memory, so no endpoint issues one query per game, run or platform. Read-only
 * transactions keep each request on a single pooled connection.
 *
 * <p>Counting rules shared with the other stats: run figures cover every run of the user (like the summary);
 * game-grouped figures (genres, developers, release eras) cover CONFIRMED games only (like by-genre and
 * by-saga), since pending imports are not in the library yet. A DLC counts as a game of its own.
 *
 * <p>Each larger breakdown lives in its own {@code *Insights} class; this service is their read-only
 * transaction boundary.
 */
@Service
public class StatsInsightsServiceImpl implements StatsInsightsService {

    private final DiaryEntryGameRepository diaryEntryGameRepository;
    private final ExperienceRepository experienceRepository;
    private final OnlinePlaytimeRepository onlinePlaytimeRepository;
    private final Clock clock;
    private final PlatformInsights platformInsights;
    private final StudioInsights studioInsights;
    private final CompletionInsights completionInsights;
    private final RatingInsights ratingInsights;
    private final GameRankingInsights gameRankingInsights;

    @Autowired
    public StatsInsightsServiceImpl(DiaryEntryGameRepository diaryEntryGameRepository,
                                    ExperienceRepository experienceRepository,
                                    OnlinePlaytimeRepository onlinePlaytimeRepository,
                                    GameRepository gameRepository,
                                    AppTimeZone appTimeZone) {
        // "Today" of the activity streaks is the users' day, not the server's (UTC in production).
        this(diaryEntryGameRepository, experienceRepository, onlinePlaytimeRepository, gameRepository,
                appTimeZone.clock());
    }

    StatsInsightsServiceImpl(DiaryEntryGameRepository diaryEntryGameRepository,
                             ExperienceRepository experienceRepository,
                             OnlinePlaytimeRepository onlinePlaytimeRepository,
                             GameRepository gameRepository,
                             Clock clock) {
        this.diaryEntryGameRepository = diaryEntryGameRepository;
        this.experienceRepository = experienceRepository;
        this.onlinePlaytimeRepository = onlinePlaytimeRepository;
        this.clock = clock;
        InsightSources sources = new InsightSources(experienceRepository, onlinePlaytimeRepository, gameRepository,
                diaryEntryGameRepository, clock);
        this.platformInsights = new PlatformInsights(diaryEntryGameRepository, experienceRepository, onlinePlaytimeRepository, clock);
        this.studioInsights = new StudioInsights(sources);
        this.completionInsights = new CompletionInsights(sources, gameRepository);
        this.ratingInsights = new RatingInsights(sources);
        this.gameRankingInsights = new GameRankingInsights(sources, diaryEntryGameRepository, experienceRepository, gameRepository);
    }

    @Override
    @Transactional(readOnly = true)
    public ActivityStatsDto getActivity(Long userId, Integer year) {
        LocalDate today = LocalDate.now(clock);
        int effectiveYear = year != null ? year : today.getYear();
        StatsServiceImpl.requireValidYear(effectiveYear);
        return activity(userId, effectiveYear, LocalDate.of(effectiveYear, 1, 1),
                LocalDate.of(effectiveYear, 12, 31), today);
    }

    @Override
    @Transactional(readOnly = true)
    public ActivityStatsDto getLastTwelveMonthsActivity(Long userId) {
        LocalDate today = LocalDate.now(clock);
        return activity(userId, today.getYear(), today.withDayOfMonth(1).minusMonths(11), today, today);
    }

    /** Diary activity from {@code from} to {@code to} (both included), reported as {@code year}. */
    private ActivityStatsDto activity(Long userId, int year, LocalDate from, LocalDate to, LocalDate today) {
        List<DiaryDayTotals> rows = diaryEntryGameRepository.sumHoursByDay(userId, from, to);

        BigDecimal totalHours = BigDecimal.ZERO;
        long[] daysByWeekday = new long[7];
        BigDecimal[] hoursByWeekday = new BigDecimal[7];
        Arrays.fill(hoursByWeekday, BigDecimal.ZERO);
        List<ActivityStatsDto.Day> days = new ArrayList<>(rows.size());
        for (DiaryDayTotals row : rows) {
            BigDecimal hours = row.hours() != null ? row.hours() : BigDecimal.ZERO;
            totalHours = totalHours.add(hours);
            int weekday = row.date().getDayOfWeek().getValue() - 1;
            daysByWeekday[weekday]++;
            hoursByWeekday[weekday] = hoursByWeekday[weekday].add(hours);
            days.add(new ActivityStatsDto.Day(row.date(), hours.doubleValue(),
                    row.gameCount() != null ? row.gameCount() : 0L));
        }

        List<ActivityStatsDto.Weekday> weekdays = new ArrayList<>(7);
        for (DayOfWeek dayOfWeek : DayOfWeek.values()) {
            int index = dayOfWeek.getValue() - 1;
            weekdays.add(new ActivityStatsDto.Weekday(dayOfWeek.getValue(), dayOfWeek.name(),
                    daysByWeekday[index], hoursByWeekday[index].doubleValue()));
        }

        List<LocalDate> playedDates = diaryEntryGameRepository.findPlayedDates(userId);
        return new ActivityStatsDto(
                year,
                totalHours.doubleValue(),
                days.size(),
                days,
                ActivityStreaks.current(playedDates, today),
                ActivityStreaks.longest(playedDates),
                weekdays,
                from,
                to);
    }

    @Override
    @Transactional(readOnly = true)
    public PlatformStatsDto getPlatforms(Long userId, Integer year) {
        return platformInsights.platforms(userId, year);
    }

    @Override
    @Transactional(readOnly = true)
    public DeveloperStatsDto getDevelopers(Long userId, int limit, int minRatedGames, Integer year) {
        return studioInsights.developers(userId, limit, minRatedGames, year);
    }

    @Override
    @Transactional(readOnly = true)
    public DeveloperStatsDto getPublishers(Long userId, int limit, int minRatedGames, Integer year) {
        return studioInsights.publishers(userId, limit, minRatedGames, year);
    }

    @Override
    @Transactional(readOnly = true)
    public ReleaseEraStatsDto getReleaseEras(Long userId, Integer year) {
        return studioInsights.releaseEras(userId, year);
    }

    @Override
    @Transactional(readOnly = true)
    public CompletionStatsDto getCompletion(Long userId, Integer year) {
        return completionInsights.completion(userId, year);
    }

    @Override
    @Transactional(readOnly = true)
    public PlayFactsDto getPlayFacts(Long userId) {
        List<PlayFactsDto.RunFact> runs = new ArrayList<>();
        List<Experience> allRuns = experienceRepository.findStatsRunsByUserId(userId);
        RunHours runHours = RunHours.of(allRuns, diaryEntryGameRepository.sumCountedRunHoursByDay(userId),
                LocalDate.now(clock));
        for (Experience run : allRuns) {
            List<PlayFactsDto.YearHours> hoursByYear = new ArrayList<>();
            runHours.byYear(run).forEach((year, hours) -> hoursByYear.add(new PlayFactsDto.YearHours(year, StatsMath.round2(hours))));
            runs.add(new PlayFactsDto.RunFact(run.getId(), run.getGameId(),
                    run.getPlatform() != null ? run.getPlatform().getId() : null,
                    ExperiencePeriod.yearOf(run), run.getStatus(), StatsMath.round2(hoursOf(run)), CompletionInsights.daysToFinish(run),
                    hoursByYear, Boolean.TRUE.equals(run.getPlatinum()), Boolean.TRUE.equals(run.getFullCompletion()),
                    run.getStatus() == ExperienceStatus.COMPLETADO && run.isBeingPlayed(), run.getRating()));
        }
        runs.sort(Comparator.comparing(PlayFactsDto.RunFact::experienceId, Comparator.nullsLast(Comparator.naturalOrder())));

        Map<Long, OnlineSplit> onlineSplits = new HashMap<>();
        List<PlayFactsDto.OnlineGame> onlineGames = new ArrayList<>();
        for (OnlinePlaytime playtime : onlinePlaytimeRepository.findAllByUserId(userId)) {
            OnlineSplit split = OnlineSplit.of(playtime);
            onlineSplits.put(playtime.getGameId(), split);
            double hours = doubleOf(playtime.getTotalHours());
            onlineGames.add(new PlayFactsDto.OnlineGame(playtime.getGameId(), split.platformIds(),
                    Boolean.TRUE.equals(playtime.getPlatinum()), Boolean.TRUE.equals(playtime.getFullCompletion()),
                    StatsMath.round2(hours), platformHours(split.ofTotal(hours))));
        }
        // Same rows as the per-year platform hours: a game "was played online" in a year with counted hours.
        List<PlayFactsDto.OnlineYear> onlineYears = new ArrayList<>();
        // The platforms of a year are the ones its diary lines name, else every platform of the playtime.
        OnlineYearPlay.byYearAndGame(diaryEntryGameRepository.sumCountedOnlineHoursByYearAndGame(userId))
                .forEach((year, games) -> games.forEach((gameId, play) -> {
                    OnlineSplit.Allocation allocation = onlineSplits.getOrDefault(gameId, OnlineSplit.NONE).ofYear(play);
                    onlineYears.add(new PlayFactsDto.OnlineYear(gameId, year, List.copyOf(allocation.platformHours().keySet()),
                            StatsMath.round2(play.hours()), platformHours(allocation)));
                }));
        onlineYears.sort(Comparator.comparing(PlayFactsDto.OnlineYear::gameId).thenComparingInt(PlayFactsDto.OnlineYear::year));
        onlineGames.sort(Comparator.comparing(PlayFactsDto.OnlineGame::gameId));
        return new PlayFactsDto(runs, onlineYears, onlineGames);
    }

    private static List<PlayFactsDto.PlatformHours> platformHours(OnlineSplit.Allocation allocation) {
        return allocation.platformHours().entrySet().stream()
                .map(entry -> new PlayFactsDto.PlatformHours(entry.getKey(), StatsMath.round2(entry.getValue())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public RatingStatsDto getRatings(Long userId, Integer year) {
        return ratingInsights.ratings(userId, year);
    }

    @Override
    @Transactional(readOnly = true)
    public GameRankingsDto getGameRankings(Long userId, int limit, Integer year) {
        return gameRankingInsights.rankings(userId, limit, year);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TopRatedGameDto> getTopRatedGames(Long userId, int limit) {
        return gameRankingInsights.topRatedGames(userId, limit);
    }
}
