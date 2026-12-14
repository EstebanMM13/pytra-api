package com.estebanmm13.pytra_api.stats.controller;

import com.estebanmm13.pytra_api.auth.security.CurrentUserResolver;
import com.estebanmm13.pytra_api.error.InvalidRequestException;
import com.estebanmm13.pytra_api.stats.dto.*;
import com.estebanmm13.pytra_api.stats.service.RunListService;
import com.estebanmm13.pytra_api.stats.service.StatsInsightsService;
import com.estebanmm13.pytra_api.stats.service.StatsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Slf4j
@RestController
@RequestMapping("/api/v1/stats")
@RequiredArgsConstructor
public class StatsController {

    /** The {@code range} of {@code /activity} that asks for the last 12 months. */
    static final String LAST_12_MONTHS = "last12";

    private final StatsService statsService;
    private final StatsInsightsService statsInsightsService;
    private final RunListService runListService;
    private final CurrentUserResolver currentUserResolver;

    @GetMapping("/summary")
    public ResponseEntity<StatsSummaryDto> getSummary() {
        return ResponseEntity.ok(statsService.getSummary(currentUserResolver.getCurrentUserId()));
    }

    @GetMapping("/by-year")
    public ResponseEntity<List<YearStatDto>> getByYear() {
        return ResponseEntity.ok(statsService.getByYear(currentUserResolver.getCurrentUserId()));
    }

    /** Years that have at least one experience, newest first (drives the year tabs). */
    @GetMapping("/years")
    public ResponseEntity<List<Integer>> getYears() {
        return ResponseEntity.ok(statsService.getYears(currentUserResolver.getCurrentUserId()));
    }

    /** Year in review; a year without data answers 200 with zeros and empty lists. */
    @GetMapping("/years/{year}")
    public ResponseEntity<YearSummaryDto> getYearSummary(@PathVariable int year) {
        return ResponseEntity.ok(statsService.getYearSummary(currentUserResolver.getCurrentUserId(), year));
    }

    /** Creates or replaces the year's free-text note; blank texts are stored as null. */
    @PutMapping("/years/{year}/note")
    public ResponseEntity<YearNoteDto> upsertYearNote(
            @PathVariable int year,
            @Valid @RequestBody YearNoteRequestDto yearNoteRequestDto) {
        return ResponseEntity.ok(statsService.upsertYearNote(currentUserResolver.getCurrentUserId(), year, yearNoteRequestDto));
    }

    /**
     * Every run of the user, a page at a time (page from 0, size 1-50, values out of range clamped): newest
     * first by start (end when undated), or {@code order=oldest}; runs without dates always last.
     */
    @GetMapping("/runs")
    public ResponseEntity<RunListPageDto> getRuns(@RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "10") int size,
                                                  @RequestParam(defaultValue = "newest") String order) {
        if (!"newest".equals(order) && !"oldest".equals(order)) {
            throw new InvalidRequestException(InvalidRequestException.INVALID_STATS_ORDER);
        }
        return ResponseEntity.ok(runListService.getRuns(currentUserResolver.getCurrentUserId(), page, size,
                "oldest".equals(order)));
    }

    /**
     * Picks the year's GOTY among the games tied on its best average ({@code gameId} null: the automatic pick
     * again) and answers the updated year summary; any other game is a 400 INVALID_GOTY_CHOICE.
     */
    @PutMapping("/years/{year}/goty")
    public ResponseEntity<YearSummaryDto> chooseGoty(@PathVariable int year,
                                                     @RequestBody YearGotyRequestDto request) {
        return ResponseEntity.ok(statsService.chooseGoty(currentUserResolver.getCurrentUserId(), year,
                request.getGameId()));
    }

    /** EN_CURSO experiences across all games, plus COMPLETADO ones in their postgame. */
    @GetMapping("/in-progress")
    public ResponseEntity<List<InProgressExperienceDto>> getInProgress() {
        return ResponseEntity.ok(statsService.getInProgress(currentUserResolver.getCurrentUserId()));
    }

    /** Hours and games per saga (all-time when year is omitted; with a year, the games played in it). */
    @GetMapping("/by-saga")
    public ResponseEntity<List<SagaStatDto>> getBySaga(@RequestParam(required = false) Integer year) {
        return ResponseEntity.ok(statsService.getBySaga(currentUserResolver.getCurrentUserId(), year));
    }

    /** Hours and games per genre (all-time when year is omitted; with a year, the games played in it). */
    @GetMapping("/by-genre")
    public ResponseEntity<List<GenreStatDto>> getByGenre(@RequestParam(required = false) Integer year) {
        return ResponseEntity.ok(statsService.getByGenre(currentUserResolver.getCurrentUserId(), year));
    }

    @GetMapping("/top-rated")
    public ResponseEntity<List<TopRatedExperienceDto>> getTopRated(
            @RequestParam(defaultValue = "10") int limit) {
        return ResponseEntity.ok(statsService.getTopRated(currentUserResolver.getCurrentUserId(), limit));
    }

    @GetMapping("/most-played/singleplayer")
    public ResponseEntity<List<MostPlayedGameDto>> getMostPlayedSingleplayer(
            @RequestParam(defaultValue = "10") int limit) {
        return ResponseEntity.ok(statsService.getMostPlayedSingleplayer(currentUserResolver.getCurrentUserId(), limit));
    }

    @GetMapping("/most-played/online")
    public ResponseEntity<List<MostPlayedGameDto>> getMostPlayedOnline(
            @RequestParam(defaultValue = "10") int limit) {
        return ResponseEntity.ok(statsService.getMostPlayedOnline(currentUserResolver.getCurrentUserId(), limit));
    }

    /**
     * Diary heatmap and weekday split of a year (current year when omitted) plus all-time streaks;
     * {@code range=last12} (without a year) covers the last 12 months instead.
     */
    @GetMapping("/activity")
    public ResponseEntity<ActivityStatsDto> getActivity(@RequestParam(required = false) Integer year,
                                                        @RequestParam(required = false) String range) {
        Long userId = currentUserResolver.getCurrentUserId();
        if (range == null) {
            return ResponseEntity.ok(statsInsightsService.getActivity(userId, year));
        }
        if (!LAST_12_MONTHS.equals(range) || year != null) {
            throw new InvalidRequestException(InvalidRequestException.INVALID_STATS_RANGE);
        }
        return ResponseEntity.ok(statsInsightsService.getLastTwelveMonthsActivity(userId));
    }

    /** Hours, games, runs and ratings per platform (all-time when year is omitted) and hours per year. */
    @GetMapping("/by-platform")
    public ResponseEntity<PlatformStatsDto> getByPlatform(@RequestParam(required = false) Integer year) {
        return ResponseEntity.ok(statsInsightsService.getPlatforms(currentUserResolver.getCurrentUserId(), year));
    }

    /**
     * Top developers by hours and by average rating (developers with minRatedGames rated games), all-time when
     * year is omitted, else of the games played in it; limit 0 lists every developer.
     */
    @GetMapping("/by-developer")
    public ResponseEntity<DeveloperStatsDto> getByDeveloper(
            @RequestParam(defaultValue = "10") int limit,
            @RequestParam(defaultValue = "2") int minRatedGames,
            @RequestParam(required = false) Integer year) {
        return ResponseEntity.ok(statsInsightsService.getDevelopers(
                currentUserResolver.getCurrentUserId(), limit, minRatedGames, year));
    }

    /** Same as by-developer grouped by publisher (each stat's {@code developer} holds the publisher). */
    @GetMapping("/by-publisher")
    public ResponseEntity<DeveloperStatsDto> getByPublisher(
            @RequestParam(defaultValue = "10") int limit,
            @RequestParam(defaultValue = "2") int minRatedGames,
            @RequestParam(required = false) Integer year) {
        return ResponseEntity.ok(statsInsightsService.getPublishers(
                currentUserResolver.getCurrentUserId(), limit, minRatedGames, year));
    }

    /** Games grouped by release decade and by release year (all-time when year is omitted; else the games played in it). */
    @GetMapping("/by-release-era")
    public ResponseEntity<ReleaseEraStatsDto> getByReleaseEra(@RequestParam(required = false) Integer year) {
        return ResponseEntity.ok(statsInsightsService.getReleaseEras(currentUserResolver.getCurrentUserId(), year));
    }

    /** Completion habits of the runs (all-time when year is omitted). */
    @GetMapping("/completion")
    public ResponseEntity<CompletionStatsDto> getCompletion(@RequestParam(required = false) Integer year) {
        return ResponseEntity.ok(statsInsightsService.getCompletion(currentUserResolver.getCurrentUserId(), year));
    }

    /** Rating profile of the runs (all-time when year is omitted). */
    @GetMapping("/ratings")
    public ResponseEntity<RatingStatsDto> getRatings(@RequestParam(required = false) Integer year) {
        return ResponseEntity.ok(statsInsightsService.getRatings(currentUserResolver.getCurrentUserId(), year));
    }

    /** Best rated games, one per game: every rated run and the online rating averaged. */
    @GetMapping("/top-rated-games")
    public ResponseEntity<List<TopRatedGameDto>> getTopRatedGames(@RequestParam(defaultValue = "10") int limit) {
        return ResponseEntity.ok(statsInsightsService.getTopRatedGames(currentUserResolver.getCurrentUserId(), limit));
    }

    /**
     * Rankings of the CONFIRMED games (replays, longest runs, short gems, diary days, pending), up to limit (1-50)
     * each: all-time when year is omitted, else what was played in it (pending games do not depend on the year).
     */
    @GetMapping("/game-rankings")
    public ResponseEntity<GameRankingsDto> getGameRankings(@RequestParam(defaultValue = "50") int limit,
                                                           @RequestParam(required = false) Integer year) {
        return ResponseEntity.ok(statsInsightsService.getGameRankings(currentUserResolver.getCurrentUserId(), limit, year));
    }

    /** Compact per-run facts (year, platform, status, hours, days to finish) and online play years, for library filters. */
    @GetMapping("/play-facts")
    public ResponseEntity<PlayFactsDto> getPlayFacts() {
        return ResponseEntity.ok(statsInsightsService.getPlayFacts(currentUserResolver.getCurrentUserId()));
    }
}
