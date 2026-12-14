package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.diary.repository.DiaryEntryGameRepository;
import com.estebanmm13.pytra_api.diary.repository.GamePlayedDay;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.games.model.GameCategory;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GameAddedRow;
import com.estebanmm13.pytra_api.games.repository.GameLabel;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.stats.dto.GameRankingsDto;
import com.estebanmm13.pytra_api.stats.dto.TopRatedGameDto;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.*;
import java.util.function.ToDoubleFunction;

import static com.estebanmm13.pytra_api.stats.service.InsightMath.clampLimit;
import static com.estebanmm13.pytra_api.stats.service.InsightMath.round1;

/** Game rankings: most replayed, longest runs, short gems, most days played and longest pending. */
final class GameRankingInsights {

    /** "Short gems": games rated at least this, over at most SHORT_GEM_MAX_HOURS total hours. */
    private static final BigDecimal SHORT_GEM_MIN_RATING = new BigDecimal("8");
    /** Total hours (runs + online) cap of a short gem. */
    private static final double SHORT_GEM_MAX_HOURS = 15;

    private final InsightSources sources;
    private final DiaryEntryGameRepository diaryEntryGameRepository;
    private final ExperienceRepository experienceRepository;
    private final GameRepository gameRepository;

    GameRankingInsights(InsightSources sources,
                        DiaryEntryGameRepository diaryEntryGameRepository,
                        ExperienceRepository experienceRepository,
                        GameRepository gameRepository) {
        this.sources = sources;
        this.diaryEntryGameRepository = diaryEntryGameRepository;
        this.experienceRepository = experienceRepository;
        this.gameRepository = gameRepository;
    }

    /**
     * The rankings of all time ({@code year} null) or of a year: there, the games and runs played in it with
     * that year's hours (a replayed game is one with 2+ runs, one of them played in the year), the short gems
     * among them and their diary days of the year. The pending games do not depend on the year.
     */
    GameRankingsDto rankings(Long userId, int limit, Integer year) {
        int cap = clampLimit(limit);
        GameParents parents = sources.gameParents(userId);
        YearPlay play = year != null ? sources.yearPlay(userId, year) : null;
        // Facts hold base games only (DLC hours folded in); DLC runs stay for the run-based lists.
        List<GameFacts> allTimeFacts = sources.confirmedGameFacts(userId, parents);
        List<GameFacts> facts = play != null ? sources.confirmedGameFacts(userId, parents, play) : allTimeFacts;
        Set<Long> confirmed = new HashSet<>();
        allTimeFacts.forEach(game -> confirmed.add(game.gameId()));
        Map<Long, String> names = new HashMap<>();
        for (GameLabel label : gameRepository.findLabelsByUserId(userId)) {
            names.put(label.id(), label.name());
        }
        Map<Long, List<Experience>> runsByGame = new LinkedHashMap<>();
        for (Experience run : experienceRepository.findAllByUserId(userId)) {
            if (confirmed.contains(run.getGameId())
                    || parents.isDlc(run.getGameId()) && confirmed.contains(parents.rankingIdOf(run.getGameId()))) {
                runsByGame.computeIfAbsent(run.getGameId(), id -> new ArrayList<>()).add(run);
            }
        }

        // Game lists skip DLCs (a DLC's runs are not replays of its base game); the longest runs list runs.
        Map<Long, List<Experience>> baseGameRuns = new LinkedHashMap<>(runsByGame);
        baseGameRuns.keySet().removeIf(parents::isDlc);
        if (play == null) {
            return new GameRankingsDto(
                    mostReplayed(baseGameRuns, names, cap, InsightMath::hoursOf),
                    longestRuns(runsByGame, names, cap, InsightMath::hoursOf),
                    shortGems(facts, names, cap),
                    mostDaysPlayed(userId, confirmed, parents, names, cap, null),
                    longestPending(userId, runsByGame, parents, names, cap));
        }
        Set<Experience> played = Collections.newSetFromMap(new IdentityHashMap<>());
        played.addAll(play.runs());
        Map<Long, List<Experience>> replayedInYear = new LinkedHashMap<>(baseGameRuns);
        replayedInYear.values().removeIf(runs -> runs.stream().noneMatch(played::contains));
        Map<Long, List<Experience>> yearRuns = new LinkedHashMap<>();
        runsByGame.forEach((gameId, runs) -> {
            List<Experience> inYear = runs.stream().filter(played::contains).toList();
            if (!inYear.isEmpty()) yearRuns.put(gameId, inYear);
        });
        return new GameRankingsDto(
                mostReplayed(replayedInYear, names, cap, play::hoursOf),
                longestRuns(yearRuns, names, cap, play::hoursOf),
                shortGems(facts, names, cap),
                mostDaysPlayed(userId, confirmed, parents, names, cap, year),
                longestPending(userId, runsByGame, parents, names, cap));
    }

    /** Games with 2+ runs, most runs first; {@code hoursOf} gives a run's hours (all time or the year's). */
    private static List<GameRankingsDto.ReplayedGame> mostReplayed(Map<Long, List<Experience>> runsByGame,
                                                                   Map<Long, String> names, int cap,
                                                                   ToDoubleFunction<Experience> hoursOf) {
        List<GameRankingsDto.ReplayedGame> replayed = new ArrayList<>();
        runsByGame.forEach((gameId, runs) -> {
            if (runs.size() >= 2) {
                double hours = runs.stream().mapToDouble(hoursOf).sum();
                replayed.add(new GameRankingsDto.ReplayedGame(gameId, nameOf(gameId, names), runs.size(), round1(hours)));
            }
        });
        replayed.sort(Comparator.comparingLong(GameRankingsDto.ReplayedGame::runCount).reversed()
                .thenComparing(Comparator.comparingDouble(GameRankingsDto.ReplayedGame::hours).reversed())
                .thenComparing(GameRankingsDto.ReplayedGame::gameName, String.CASE_INSENSITIVE_ORDER));
        return replayed.stream().limit(cap).toList();
    }

    /** Runs by their hours ({@code hoursOf}: all time or the year's), longest first. */
    private static List<GameRankingsDto.LongRun> longestRuns(Map<Long, List<Experience>> runsByGame,
                                                             Map<Long, String> names, int cap,
                                                             ToDoubleFunction<Experience> hoursOf) {
        return runsByGame.values().stream()
                .flatMap(List::stream)
                .filter(run -> hoursOf.applyAsDouble(run) > 0)
                .sorted(Comparator.comparingDouble(hoursOf).reversed()
                        .thenComparing(Experience::getId))
                .limit(cap)
                .map(run -> new GameRankingsDto.LongRun(run.getId(), run.getGameId(), nameOf(run.getGameId(), names),
                        run.getRunLabel(), round1(hoursOf.applyAsDouble(run))))
                .toList();
    }

    /**
     * Best rated games, one row each: the mean of every rated run and the online rating (see
     * {@link InsightSources#confirmedGameFacts}). Ties: more hours first, then the name.
     */
    List<TopRatedGameDto> topRatedGames(Long userId, int limit) {
        Map<Long, String> names = new HashMap<>();
        for (GameLabel label : gameRepository.findLabelsByUserId(userId)) {
            names.put(label.id(), label.name());
        }
        return sources.confirmedGameFacts(userId).stream()
                .filter(game -> game.rating() != null)
                .map(game -> new TopRatedGameDto(game.gameId(), nameOf(game.gameId(), names),
                        game.rating().setScale(2, RoundingMode.HALF_UP), game.ratedCount(), round1(game.hours())))
                .sorted(Comparator.comparing(TopRatedGameDto::rating).reversed()
                        .thenComparing(Comparator.comparingDouble(TopRatedGameDto::hours).reversed())
                        .thenComparing(TopRatedGameDto::gameName, String.CASE_INSENSITIVE_ORDER))
                .limit(clampLimit(limit))
                .toList();
    }

    private static List<GameRankingsDto.ShortGem> shortGems(List<GameFacts> facts, Map<Long, String> names, int cap) {
        return facts.stream()
                .filter(game -> game.rating() != null && game.rating().compareTo(SHORT_GEM_MIN_RATING) >= 0
                        && game.hours() > 0 && game.hours() <= SHORT_GEM_MAX_HOURS)
                .map(game -> new GameRankingsDto.ShortGem(game.gameId(), nameOf(game.gameId(), names),
                        game.rating().setScale(2, RoundingMode.HALF_UP), round1(game.hours())))
                .sorted(Comparator.comparing(GameRankingsDto.ShortGem::rating).reversed()
                        .thenComparingDouble(GameRankingsDto.ShortGem::hours)
                        .thenComparing(GameRankingsDto.ShortGem::gameName, String.CASE_INSENSITIVE_ORDER))
                .limit(cap)
                .toList();
    }

    /**
     * Distinct diary days per game (of {@code year} when given); a DLC's days count for its base game, a day both
     * were played only once.
     */
    private List<GameRankingsDto.DaysPlayedGame> mostDaysPlayed(Long userId, Set<Long> confirmed, GameParents parents,
                                                                Map<Long, String> names, int cap, Integer year) {
        Map<Long, Set<LocalDate>> daysByGame = new HashMap<>();
        for (GamePlayedDay row : diaryEntryGameRepository.findPlayedDaysByUserId(userId)) {
            if (year != null && (row.day() == null || row.day().getYear() != year)) continue;
            Long gameId = parents.rankingIdOf(row.gameId());
            if (confirmed.contains(gameId)) {
                daysByGame.computeIfAbsent(gameId, id -> new HashSet<>()).add(row.day());
            }
        }
        return daysByGame.entrySet().stream()
                .map(entry -> new GameRankingsDto.DaysPlayedGame(entry.getKey(), nameOf(entry.getKey(), names),
                        (long) entry.getValue().size()))
                .sorted(Comparator.comparingLong(GameRankingsDto.DaysPlayedGame::days).reversed()
                        .thenComparing(GameRankingsDto.DaysPlayedGame::gameName, String.CASE_INSENSITIVE_ORDER))
                .limit(cap)
                .toList();
    }

    /**
     * Pending games as the library's "Pendiente" tab sees them: games in the backlog (Game#backlog), or
     * SINGLEPLAYER games with no runs yet (online and hybrid games without runs are tracked by online playtime
     * instead); all waiting since the game was added.
     */
    private List<GameRankingsDto.PendingGame> longestPending(Long userId, Map<Long, List<Experience>> runsByGame,
                                                             GameParents parents, Map<Long, String> names, int cap) {
        List<GameRankingsDto.PendingGame> pending = new ArrayList<>();
        for (GameAddedRow game : gameRepository.findAddedRowsByUserIdAndReviewStatus(userId, ReviewStatus.CONFIRMED)) {
            if (parents.isDlc(game.gameId())) {
                continue;
            }
            List<Experience> runs = runsByGame.get(game.gameId());
            boolean unplayed = (runs == null || runs.isEmpty()) && game.category() == GameCategory.SINGLEPLAYER;
            if (Boolean.TRUE.equals(game.backlog()) || unplayed) {
                pending.add(new GameRankingsDto.PendingGame(game.gameId(), nameOf(game.gameId(), names),
                        null, null, game.createdAt()));
            }
        }
        pending.sort(Comparator.comparing(GameRankingsDto.PendingGame::pendingSince,
                        Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(GameRankingsDto.PendingGame::gameId));
        return pending.stream().limit(cap).toList();
    }

    private static String nameOf(Long gameId, Map<Long, String> names) {
        return names.getOrDefault(gameId, "Unknown");
    }
}
