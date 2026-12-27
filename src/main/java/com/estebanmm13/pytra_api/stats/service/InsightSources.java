package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.diary.repository.DiaryEntryGameRepository;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperiencePeriod;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.experiences.repository.GameRunTotals;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRepository;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRow;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GameGenreRow;
import com.estebanmm13.pytra_api.games.repository.GameReleaseRow;
import com.estebanmm13.pytra_api.games.repository.GameRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.estebanmm13.pytra_api.stats.service.InsightMath.doubleOf;

/** Whole-user queries that more than one stats insight reads. */
final class InsightSources {

    /** Scale of the intermediate per-game rating means, so group means round only once. */
    private static final int GAME_RATING_SCALE = 10;

    private final ExperienceRepository experienceRepository;
    private final OnlinePlaytimeRepository onlinePlaytimeRepository;
    private final GameRepository gameRepository;
    private final DiaryEntryGameRepository diaryEntryGameRepository;
    private final Clock clock;

    InsightSources(ExperienceRepository experienceRepository,
                   OnlinePlaytimeRepository onlinePlaytimeRepository,
                   GameRepository gameRepository,
                   DiaryEntryGameRepository diaryEntryGameRepository,
                   Clock clock) {
        this.experienceRepository = experienceRepository;
        this.onlinePlaytimeRepository = onlinePlaytimeRepository;
        this.gameRepository = gameRepository;
        this.diaryEntryGameRepository = diaryEntryGameRepository;
        this.clock = clock;
    }

    /** What the user played in {@code year} (validated), with the year summary's rules. */
    YearPlay yearPlay(Long userId, int year) {
        StatsServiceImpl.requireValidYear(year);
        return yearPlay(userId, year, experienceRepository.findStatsRunsByUserId(userId));
    }

    /** Same, over runs already loaded: {@link YearPlay} knows a run by identity, so the caller must reuse them. */
    YearPlay yearPlay(Long userId, int year, List<Experience> allRuns) {
        StatsServiceImpl.requireValidYear(year);
        return YearPlay.of(year, allRuns,
                diaryEntryGameRepository.sumCountedRunHoursByDay(userId),
                diaryEntryGameRepository.sumCountedOnlineHoursByYearAndGame(userId), LocalDate.now(clock));
    }

    /**
     * The facts of the CONFIRMED games played in {@code play}'s year: that year's hours (runs and online) and the rating of the runs ending in the year (the online rating has no year, so it is left out).
     */
    List<GameFacts> confirmedGameFacts(Long userId, YearPlay play) {
        Map<Long, Double> hours = play.hoursByGame();
        Map<Long, BigDecimal> ratingSums = new HashMap<>();
        Map<Long, Long> ratedCounts = new HashMap<>();
        for (Experience run : play.runs()) {
            if (run.getRating() != null && Objects.equals(ExperiencePeriod.yearOf(run), play.year())) {
                ratingSums.merge(run.getGameId(), run.getRating(), BigDecimal::add);
                ratedCounts.merge(run.getGameId(), 1L, Long::sum);
            }
        }
        List<GameFacts> facts = new ArrayList<>();
        for (GameReleaseRow game : gameRepository.findReleaseRowsByUserIdAndReviewStatus(userId, ReviewStatus.CONFIRMED)) {
            if (!hours.containsKey(game.gameId())) {
                continue;
            }
            long ratedCount = ratedCounts.getOrDefault(game.gameId(), 0L);
            BigDecimal rating = ratedCount == 0 ? null : ratingSums.get(game.gameId())
                    .divide(BigDecimal.valueOf(ratedCount), GAME_RATING_SCALE, RoundingMode.HALF_UP);
            facts.add(new GameFacts(game.gameId(), game.developer(), game.publisher(), game.releaseDate(),
                    hours.get(game.gameId()), rating, ratedCount));
        }
        return facts;
    }

    /** {@link #confirmedGameFacts(Long)} of all time ({@code year} null) or of {@code year}. */
    List<GameFacts> confirmedGameFacts(Long userId, Integer year) {
        return year == null ? confirmedGameFacts(userId) : confirmedGameFacts(userId, yearPlay(userId, year));
    }

    /**
     * Three whole-user queries: game projections, run totals per game and online playtime rows. A game's
     * rating is the mean of its rated runs and its online general rating, each counting once (like the summary).
     * A DLC is a game of its own here, with its own hours and rating.
     */
    List<GameFacts> confirmedGameFacts(Long userId) {
        Map<Long, GameRunTotals> runsByGame = new HashMap<>();
        for (GameRunTotals totals : experienceRepository.totalsGroupedByGameId(userId)) {
            runsByGame.put(totals.gameId(), totals);
        }
        Map<Long, OnlinePlaytimeRow> onlineByGame = new HashMap<>();
        for (OnlinePlaytimeRow row : onlinePlaytimeRepository.findRowsByUserId(userId)) {
            onlineByGame.put(row.gameId(), row);
        }

        List<GameReleaseRow> games = gameRepository.findReleaseRowsByUserIdAndReviewStatus(userId, ReviewStatus.CONFIRMED);
        Map<Long, Double> ownHours = new LinkedHashMap<>();
        for (GameReleaseRow game : games) {
            GameRunTotals runs = runsByGame.get(game.gameId());
            OnlinePlaytimeRow online = onlineByGame.get(game.gameId());
            ownHours.put(game.gameId(), (runs != null ? doubleOf(runs.hours()) : 0)
                    + (online != null ? doubleOf(online.totalHours()) : 0));
        }

        List<GameFacts> facts = new ArrayList<>();
        for (GameReleaseRow game : games) {
            GameRunTotals runs = runsByGame.get(game.gameId());
            OnlinePlaytimeRow online = onlineByGame.get(game.gameId());
            double hours = ownHours.getOrDefault(game.gameId(), 0.0);
            BigDecimal ratingSum = runs != null ? runs.ratingSum() : null;
            long ratedCount = runs != null && runs.ratedCount() != null ? runs.ratedCount() : 0;
            if (online != null && online.generalRating() != null) {
                ratingSum = StatsMath.sum(ratingSum, online.generalRating());
                ratedCount++;
            }
            BigDecimal rating = ratedCount == 0 || ratingSum == null ? null
                    : ratingSum.divide(BigDecimal.valueOf(ratedCount), GAME_RATING_SCALE, RoundingMode.HALF_UP);
            facts.add(new GameFacts(game.gameId(), game.developer(), game.publisher(), game.releaseDate(), hours, rating,
                    ratedCount));
        }
        return facts;
    }

    /** Every run of the user, or only those of {@code year} (ExperiencePeriod year rule). */
    List<Experience> runsInScope(Long userId, Integer year) {
        List<Experience> runs = experienceRepository.findStatsRunsByUserId(userId);
        if (year == null) {
            return runs;
        }
        return runs.stream().filter(run -> year.equals(ExperiencePeriod.yearOf(run))).toList();
    }

    /** Genres of the CONFIRMED games, per game id (games without genres are absent). */
    Map<Long, List<GameGenreRow>> confirmedGenresByGame(Long userId) {
        Map<Long, List<GameGenreRow>> byGame = new HashMap<>();
        for (GameGenreRow row : gameRepository.findGenreRowsByUserIdAndReviewStatus(userId, ReviewStatus.CONFIRMED)) {
            byGame.computeIfAbsent(row.gameId(), id -> new ArrayList<>()).add(row);
        }
        return byGame;
    }
}
