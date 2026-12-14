package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperiencePeriod;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.Genre;
import com.estebanmm13.pytra_api.stats.dto.MostPlayedGameDto;
import com.estebanmm13.pytra_api.stats.dto.RatedGameBriefDto;
import com.estebanmm13.pytra_api.stats.dto.RatedGameDto;
import com.estebanmm13.pytra_api.stats.dto.YearGenreStatDto;
import com.estebanmm13.pytra_api.stats.dto.YearSagaStatDto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Automatic yearly highlights, replicating the user's Obsidian rules. Pure: works on already loaded
 * experiences and games (saga and genres initialized), so it is unit-testable without a database.
 *
 * <p>Two year attributions, deliberately different from {@code ExperiencePeriod} (which drives the counts
 * of the year summary):
 * <ul>
 *   <li><b>Completed in year</b>: status COMPLETADO and {@code endDate} in the year. Feeds goty,
 *       topRated, topSagas, topGenres, surprises and disappointments.</li>
 *   <li><b>Abandoned in year</b>: status ABANDONADO and its {@link ExperiencePeriod#yearOf year} (the year
 *       field, else the end date, else the start date: no end date needed) is the year. Feeds disappointments
 *       only, averaged with the game's completed-in-year runs: dropping a game says something about it,
 *       but a run never finished is never a goty, top rated or surprise.</li>
 *   <li><b>Played in year</b>: the run's hours played in the year ({@code RunHours}: diary days, the rest
 *       spread from start to credits or postgame end), any status. Feeds mostPlayed only. The 3-argument
 *       {@code compute} keeps the old rule (the {@code year} field equals the year, all the run's hours).</li>
 * </ul>
 * Averages are rounded to 2 decimals before ranking and before the inclusive thresholds
 * (surprise >= 8.5, disappointment <= 6). Ties: more hours first, then game name.
 *
 * <p>DLCs (games with a base game in {@code gamesById}) are part of their base game: their hours count for it
 * in mostPlayed and they are never a rated highlight of their own (their ratings never change the base game's).
 * Sagas and genres count the base game once.
 */
public final class YearHighlightsCalculator {

    public static final int TOP_LIMIT = 5;
    public static final int SURPRISE_LIMIT = 3;
    public static final int DISAPPOINTMENT_LIMIT = 3;
    public static final BigDecimal SURPRISE_MIN_RATING = new BigDecimal("8.5");
    public static final BigDecimal DISAPPOINTMENT_MAX_RATING = new BigDecimal("6");

    private static final Comparator<String> BY_NAME =
            Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER);

    private static final Comparator<RatedGameDto> BEST_FIRST = Comparator
            .comparing(RatedGameDto::getAvgRating, Comparator.reverseOrder())
            .thenComparing(RatedGameDto::getTotalHours, Comparator.reverseOrder())
            .thenComparing(RatedGameDto::getGameName, BY_NAME)
            .thenComparing(RatedGameDto::getGameId);

    private static final Comparator<RatedGameDto> WORST_FIRST = Comparator
            .comparing(RatedGameDto::getAvgRating)
            .thenComparing(RatedGameDto::getTotalHours, Comparator.reverseOrder())
            .thenComparing(RatedGameDto::getGameName, BY_NAME)
            .thenComparing(RatedGameDto::getGameId);

    private YearHighlightsCalculator() {
    }

    /**
     * @param gotyTies   the other games with the GOTY's average, in ranking order; empty without a tie
     * @param gotyChosen the GOTY is the user's pick among the tied games, not the automatic one
     */
    public record YearHighlights(
            RatedGameDto goty,
            List<RatedGameDto> topRated,
            List<MostPlayedGameDto> mostPlayed,
            List<YearSagaStatDto> topSagas,
            List<YearGenreStatDto> topGenres,
            List<RatedGameBriefDto> surprises,
            List<RatedGameBriefDto> disappointments,
            List<RatedGameDto> gotyTies,
            boolean gotyChosen) {
    }

    public static boolean isCompletedIn(Experience experience, int year) {
        return experience.getStatus() == ExperienceStatus.COMPLETADO
                && experience.getEndDate() != null
                && experience.getEndDate().getYear() == year;
    }

    public static boolean isAbandonedIn(Experience experience, int year) {
        return experience.getStatus() == ExperienceStatus.ABANDONADO
                && Integer.valueOf(year).equals(ExperiencePeriod.yearOf(experience));
    }

    public static boolean isPlayedIn(Experience experience, int year) {
        return experience.getYear() != null
                && experience.getYear() == year
                && experience.getHours() != null;
    }

    /**
     * @param experiences all the user's experiences (filtered here)
     * @param gamesById   the user's games with saga and genres loaded
     */
    public static YearHighlights compute(int year, Collection<Experience> experiences, Map<Long, Game> gamesById) {
        return compute(year, experiences, gamesById,
                experience -> isPlayedIn(experience, year) ? experience.getHours() : 0);
    }

    /**
     * @param hoursInYear hours of a run played in the year (feeds mostPlayed: games with hours above 0)
     */
    public static YearHighlights compute(int year, Collection<Experience> experiences, Map<Long, Game> gamesById,
                                         java.util.function.ToDoubleFunction<Experience> hoursInYear) {
        return compute(year, experiences, gamesById, hoursInYear, null);
    }

    /**
     * @param gotyChoice the game the user picked as GOTY; it wins only while it ties on the best average (more
     *                   hours, then the name, break the tie otherwise)
     */
    public static YearHighlights compute(int year, Collection<Experience> experiences, Map<Long, Game> gamesById,
                                         java.util.function.ToDoubleFunction<Experience> hoursInYear,
                                         Long gotyChoice) {
        GameParents parents = GameParents.ofGames(gamesById.values());
        List<Experience> completed = new ArrayList<>();
        List<Experience> abandoned = new ArrayList<>();
        Map<Long, Double> playedHours = new HashMap<>();
        for (Experience experience : experiences) {
            if (!gamesById.containsKey(experience.getGameId())) {
                continue;
            }
            if (isCompletedIn(experience, year)) completed.add(experience);
            if (isAbandonedIn(experience, year)) abandoned.add(experience);
            double hours = hoursInYear.applyAsDouble(experience);
            if (hours > 0) playedHours.merge(parents.rankingIdOf(experience.getGameId()), hours, Double::sum);
        }

        List<RatedGameDto> ranked = new ArrayList<>(rankByRating(
                completed.stream().filter(run -> !parents.isDlc(run.getGameId())).toList(), gamesById));
        List<RatedGameDto> tied = tiedOnTop(ranked);
        boolean gotyChosen = tied.size() > 1 && tied.stream().anyMatch(game -> game.getGameId().equals(gotyChoice));
        if (gotyChosen) {
            // The pick leads the tie (and the top rated); the others keep their order behind it.
            RatedGameDto chosen = tied.stream().filter(game -> game.getGameId().equals(gotyChoice)).findFirst().orElseThrow();
            ranked.remove(chosen);
            ranked.addFirst(chosen);
        }
        RatedGameDto goty = ranked.isEmpty() ? null : ranked.getFirst();
        List<RatedGameDto> gotyTies = tied.size() > 1 ? ranked.subList(1, tied.size()).stream().toList() : List.of();

        List<RatedGameBriefDto> surprises = ranked.stream()
                .filter(game -> game.getAvgRating().compareTo(SURPRISE_MIN_RATING) >= 0)
                .filter(game -> goty == null || !game.getGameId().equals(goty.getGameId()))
                .limit(SURPRISE_LIMIT)
                .map(YearHighlightsCalculator::brief)
                .toList();

        List<Experience> finishedOrDropped = new ArrayList<>(completed);
        finishedOrDropped.addAll(abandoned);
        List<RatedGameBriefDto> disappointments = rankByRating(
                finishedOrDropped.stream().filter(run -> !parents.isDlc(run.getGameId())).toList(), gamesById)
                .stream()
                .filter(game -> game.getAvgRating().compareTo(DISAPPOINTMENT_MAX_RATING) <= 0)
                .sorted(WORST_FIRST)
                .limit(DISAPPOINTMENT_LIMIT)
                .map(YearHighlightsCalculator::brief)
                .toList();

        return new YearHighlights(
                goty,
                ranked.stream().limit(TOP_LIMIT).toList(),
                mostPlayed(playedHours, gamesById),
                topSagas(completed, gamesById, parents),
                topGenres(completed, gamesById, parents),
                surprises,
                disappointments,
                gotyTies,
                gotyChosen);
    }

    /** The leading games of a best-first ranking that share its first average. */
    private static List<RatedGameDto> tiedOnTop(List<RatedGameDto> ranked) {
        if (ranked.isEmpty()) return List.of();
        BigDecimal best = ranked.getFirst().getAvgRating();
        return ranked.stream().takeWhile(game -> game.getAvgRating().compareTo(best) == 0).toList();
    }

    /** Games with at least one rated run among {@code runs}, best average first. */
    private static List<RatedGameDto> rankByRating(List<Experience> completed, Map<Long, Game> gamesById) {
        Map<Long, List<Experience>> byGame = groupBy(completed, Experience::getGameId);
        List<RatedGameDto> ranked = new ArrayList<>();
        byGame.forEach((gameId, runs) -> {
            BigDecimal avg = StatsMath.averageRating(runs.stream().map(Experience::getRating).toList());
            if (avg != null) {
                Game game = gamesById.get(gameId);
                ranked.add(new RatedGameDto(gameId, game.getName(), avg, runs.size(), sumHours(runs),
                        game.getCoverImageUrl()));
            }
        });
        ranked.sort(BEST_FIRST);
        return ranked;
    }

    private static List<MostPlayedGameDto> mostPlayed(Map<Long, Double> playedHours, Map<Long, Game> gamesById) {
        List<MostPlayedGameDto> result = new ArrayList<>();
        playedHours.forEach((gameId, hours) ->
                result.add(new MostPlayedGameDto(gameId, gamesById.get(gameId).getName(), StatsMath.round2(hours))));
        result.sort(Comparator
                .comparing(MostPlayedGameDto::getTotalHours, Comparator.reverseOrder())
                .thenComparing(MostPlayedGameDto::getGameName, BY_NAME)
                .thenComparing(MostPlayedGameDto::getGameId));
        return result.stream().limit(TOP_LIMIT).toList();
    }

    private static List<YearSagaStatDto> topSagas(List<Experience> completed, Map<Long, Game> gamesById,
                                                  GameParents parents) {
        Map<Long, Bucket> buckets = new LinkedHashMap<>();
        for (Experience experience : completed) {
            Game game = gamesById.get(experience.getGameId());
            if (game.getSaga() != null) {
                buckets.computeIfAbsent(game.getSaga().getId(), id -> new Bucket(id, game.getSaga().getName()))
                        .add(experience, parents.rankingIdOf(experience.getGameId()));
            }
        }
        return sortedBuckets(buckets.values()).stream()
                .map(b -> new YearSagaStatDto(b.id, b.name, b.experienceCount, b.gameIds.size(), b.totalHours))
                .toList();
    }

    /** Each run counts once for every genre of its game. */
    private static List<YearGenreStatDto> topGenres(List<Experience> completed, Map<Long, Game> gamesById,
                                                    GameParents parents) {
        Map<Long, Bucket> buckets = new LinkedHashMap<>();
        for (Experience experience : completed) {
            for (Genre genre : gamesById.get(experience.getGameId()).getGenres()) {
                buckets.computeIfAbsent(genre.getId(), id -> new Bucket(id, genre.getName()))
                        .add(experience, parents.rankingIdOf(experience.getGameId()));
            }
        }
        return sortedBuckets(buckets.values()).stream()
                .map(b -> new YearGenreStatDto(b.id, b.name, b.experienceCount, b.gameIds.size(), b.totalHours))
                .toList();
    }

    private static List<Bucket> sortedBuckets(Collection<Bucket> buckets) {
        return buckets.stream()
                .sorted(Comparator
                        .comparingLong((Bucket b) -> b.experienceCount).reversed()
                        .thenComparing(b -> b.totalHours, Comparator.reverseOrder())
                        .thenComparing(b -> b.name, BY_NAME)
                        .thenComparing(b -> b.id))
                .limit(TOP_LIMIT)
                .toList();
    }

    private static RatedGameBriefDto brief(RatedGameDto game) {
        return new RatedGameBriefDto(game.getGameId(), game.getGameName(), game.getAvgRating());
    }

    private static double sumHours(List<Experience> runs) {
        double total = 0;
        for (Experience run : runs) {
            total += run.getHours() != null ? run.getHours() : 0.0;
        }
        return total;
    }

    private static <K> Map<K, List<Experience>> groupBy(List<Experience> experiences, Function<Experience, K> key) {
        Map<K, List<Experience>> grouped = new LinkedHashMap<>();
        for (Experience experience : experiences) {
            grouped.computeIfAbsent(key.apply(experience), k -> new ArrayList<>()).add(experience);
        }
        return grouped;
    }

    private static final class Bucket {
        final Long id;
        final String name;
        final Set<Long> gameIds = new HashSet<>();
        long experienceCount;
        double totalHours;

        Bucket(Long id, String name) {
            this.id = id;
            this.name = name;
        }

        /** {@code gameId}: the game the run counts for (the base game of a DLC). */
        void add(Experience experience, Long gameId) {
            experienceCount++;
            gameIds.add(gameId);
            totalHours += experience.getHours() != null ? experience.getHours() : 0.0;
        }
    }
}
