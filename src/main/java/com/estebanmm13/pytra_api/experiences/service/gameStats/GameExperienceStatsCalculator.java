package com.estebanmm13.pytra_api.experiences.service.gameStats;

import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperiencePeriod;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.experiences.model.OnlinePlaytime;
import com.estebanmm13.pytra_api.experiences.model.Ratings;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRepository;
import com.estebanmm13.pytra_api.platforms.mapper.PlatformMapper;
import com.estebanmm13.pytra_api.platforms.model.Platform;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Computes {@link GameExperienceStats} with TWO queries per call (all the user's experiences and all their
 * online playtimes, platforms included), grouped in memory, so listing the library never runs a query per game.
 */
@Component
@RequiredArgsConstructor
public class GameExperienceStatsCalculator {

    private final ExperienceRepository experienceRepository;
    private final OnlinePlaytimeRepository onlinePlaytimeRepository;

    /**
     * Stats keyed by game id; games without experiences nor online playtime are absent
     * (use {@link GameExperienceStats#EMPTY}).
     */
    public Map<Long, GameExperienceStats> byGame(Long userId) {
        Map<Long, List<Experience>> grouped = new HashMap<>();
        for (Experience experience : experienceRepository.findStatsRunsByUserId(userId)) {
            grouped.computeIfAbsent(experience.getGameId(), id -> new ArrayList<>()).add(experience);
        }
        Map<Long, OnlinePlaytime> onlineByGame = new HashMap<>();
        for (OnlinePlaytime online : onlinePlaytimeRepository.findAllByUserId(userId)) {
            onlineByGame.put(online.getGameId(), online);
            grouped.computeIfAbsent(online.getGameId(), id -> new ArrayList<>());
        }
        Map<Long, GameExperienceStats> result = new HashMap<>();
        grouped.forEach((gameId, experiences) -> result.put(gameId, of(experiences, onlineByGame.get(gameId))));
        return result;
    }

    public GameExperienceStats forGame(Long gameId, Long userId) {
        return of(experienceRepository.findAllByGameIdAndUserId(gameId, userId),
                onlinePlaytimeRepository.findByGameIdAndUserId(gameId, userId).orElse(null));
    }

    /** Stats over runs only (no online playtime). */
    public static GameExperienceStats of(List<Experience> experiences) {
        return of(experiences, null);
    }

    /**
     * Stats over the runs plus the game's online playtime ({@code online} may be null). Online hours add to
     * {@code totalHours}, its rating competes for {@code bestRating} and joins {@code averageRating}, its platforms join {@code platforms} and its
     * platinum / 100% flags count for {@code hasPlatinum} / {@code hasFullCompletion}; run-only aggregates (count,
     * status, year, last played) ignore it. {@code lastActivityAt} adds the online playtime's last session to
     * {@code lastPlayedAt}.
     */
    public static GameExperienceStats of(List<Experience> experiences, OnlinePlaytime online) {
        if (experiences.isEmpty() && online == null) {
            return GameExperienceStats.EMPTY;
        }
        double totalHours = 0;
        BigDecimal bestRating = null;
        BigDecimal ratingSum = BigDecimal.ZERO;
        int ratedCount = 0;
        Integer lastPlayedYear = null;
        boolean hasPlatinum = false;
        boolean hasFullCompletion = false;
        Experience latest = null;
        Map<Long, Platform> platformsById = new LinkedHashMap<>();
        LocalDate lastPlayedAt = null;
        LocalDate lastOnlineSession = null;

        for (Experience experience : experiences) {
            totalHours += experience.getHours() != null ? experience.getHours() : 0.0;
            if (experience.getRating() != null && (bestRating == null || experience.getRating().compareTo(bestRating) > 0)) {
                bestRating = experience.getRating();
            }
            if (experience.getRating() != null) {
                ratingSum = ratingSum.add(experience.getRating());
                ratedCount++;
            }
            // The postgame is play too: its end counts as the last time the run was played.
            Integer year = ExperiencePeriod.yearOf(experience);
            if (experience.getPostgameEndDate() != null
                    && (year == null || experience.getPostgameEndDate().getYear() > year)) {
                year = experience.getPostgameEndDate().getYear();
            }
            if (year != null && (lastPlayedYear == null || year > lastPlayedYear)) {
                lastPlayedYear = year;
            }
            hasPlatinum |= Boolean.TRUE.equals(experience.getPlatinum());
            hasFullCompletion |= Boolean.TRUE.equals(experience.getFullCompletion());
            if (experience.getPlatform() != null) {
                platformsById.putIfAbsent(experience.getPlatform().getId(), experience.getPlatform());
            }
            lastPlayedAt = latestOf(latestOf(latestOf(lastPlayedAt, experience.getEndDate()), experience.getStartDate()),
                    experience.getPostgameEndDate());
            if (latest == null || ExperiencePeriod.RECENCY.compare(experience, latest) > 0) {
                latest = experience;
            }
        }
        if (online != null) {
            totalHours += online.getTotalHours() != null ? online.getTotalHours() : 0.0;
            BigDecimal onlineRating = online.getGeneralRating();
            if (onlineRating != null && (bestRating == null || onlineRating.compareTo(bestRating) > 0)) {
                bestRating = onlineRating;
            }
            if (onlineRating != null) {
                ratingSum = ratingSum.add(onlineRating);
                ratedCount++;
            }
            hasPlatinum |= Boolean.TRUE.equals(online.getPlatinum());
            hasFullCompletion |= Boolean.TRUE.equals(online.getFullCompletion());
            if (online.getLastSessionAt() != null) {
                lastOnlineSession = online.getLastSessionAt().toLocalDate();
            }
            if (online.getPlatforms() != null) {
                for (Platform platform : online.getPlatforms()) {
                    platformsById.putIfAbsent(platform.getId(), platform);
                }
            }
        }
        return new GameExperienceStats(
                experiences.size(), totalHours, Ratings.normalize(bestRating),
                ratedCount == 0 ? null
                        : Ratings.normalize(ratingSum.divide(BigDecimal.valueOf(ratedCount), 2, RoundingMode.HALF_UP)),
                latest != null ? latest.getStatus() : null,
                latest != null && latest.getStatus() == ExperienceStatus.COMPLETADO && latest.isBeingPlayed(),
                lastPlayedYear, hasPlatinum, hasFullCompletion,
                platformsById.values().stream().sorted(PlatformMapper.CATALOG_ORDER).toList(), lastPlayedAt,
                latestOf(lastPlayedAt, lastOnlineSession));
    }

    private static LocalDate latestOf(LocalDate current, LocalDate candidate) {
        if (candidate == null) return current;
        return current == null || candidate.isAfter(current) ? candidate : current;
    }
}
