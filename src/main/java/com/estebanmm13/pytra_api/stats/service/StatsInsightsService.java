package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.stats.dto.*;

import java.util.List;

/**
 * Deeper stats breakdowns (activity, platforms, developers, release eras, completion habits, rating
 * profile). Every method is scoped to one user. An optional {@code year} uses the same year rule as the
 * other stats ({@link com.estebanmm13.pytra_api.experiences.model.ExperiencePeriod#yearOf}); null means
 * all-time unless a method says otherwise.
 */
public interface StatsInsightsService {

    /** Diary activity of {@code year} (current year when null) plus all-time streaks. */
    ActivityStatsDto getActivity(Long userId, Integer year);

    /** Diary activity of the last 12 months (the current month and the 11 before it, up to today) plus all-time streaks. */
    ActivityStatsDto getLastTwelveMonthsActivity(Long userId);

    /** Per-platform hours, games, runs and ratings in scope, plus every year's hours per platform. */
    PlatformStatsDto getPlatforms(Long userId, Integer year);

    /**
     * Developers of the CONFIRMED games: top {@code limit} (1-50) by hours, and top {@code limit} by average
     * rating among those with at least {@code minRatedGames} (min 1) rated games. With a year, only the games
     * played in it, with that year's hours and the ratings of the runs ending in it.
     */
    DeveloperStatsDto getDevelopers(Long userId, int limit, int minRatedGames, Integer year);

    /** Same as {@link #getDevelopers} grouped by publisher; each stat's {@code developer} holds the publisher. */
    DeveloperStatsDto getPublishers(Long userId, int limit, int minRatedGames, Integer year);

    /** CONFIRMED games grouped by release decade and release year (with a year, the games played in it). */
    ReleaseEraStatsDto getReleaseEras(Long userId, Integer year);

    default DeveloperStatsDto getDevelopers(Long userId, int limit, int minRatedGames) {
        return getDevelopers(userId, limit, minRatedGames, null);
    }

    default DeveloperStatsDto getPublishers(Long userId, int limit, int minRatedGames) {
        return getPublishers(userId, limit, minRatedGames, null);
    }

    default ReleaseEraStatsDto getReleaseEras(Long userId) {
        return getReleaseEras(userId, null);
    }

    /** Time to finish, abandonment per genre, hours versus rating and replays of the runs in scope. */
    CompletionStatsDto getCompletion(Long userId, Integer year);

    /** Histogram, mean, median and standard deviation of the run ratings in scope, by genre and platform. */
    RatingStatsDto getRatings(Long userId, Integer year);

    /** Every run's year, platform, status, hours and days to finish, plus the years of counted online diary hours. */
    PlayFactsDto getPlayFacts(Long userId);

    /**
     * Game rankings of the CONFIRMED games, each list capped at {@code limit} (1-50). With a year: the games and
     * runs played in it, with that year's hours and diary days; the pending games are the same whatever the year.
     */
    GameRankingsDto getGameRankings(Long userId, int limit, Integer year);

    default GameRankingsDto getGameRankings(Long userId, int limit) {
        return getGameRankings(userId, limit, null);
    }

    /** Best rated games, one row per game (every rated run and the online rating averaged). */
    List<TopRatedGameDto> getTopRatedGames(Long userId, int limit);
}
