package com.estebanmm13.pytra_api.experiences.repository;

import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.games.model.ExternalPlatform;
import com.estebanmm13.pytra_api.stats.dto.RunListItemDto;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ExperienceRepository extends JpaRepository<Experience, Long> {
    /**
     * The runs of a user for the statistics: read-only copies without the texts (summary, pros, cons, notes),
     * which no statistic uses and are most of a run's size. Each query returns new instances, so runs of two
     * queries must be matched by id, never by identity.
     */
    String STATS_RUNS = """
            SELECT new com.estebanmm13.pytra_api.experiences.model.Experience(
                       e.id, e.userId, e.gameId, e.runLabel, e.year, e.status, e.rating, e.hours, e.startDate,
                       e.endDate, p, e.platinum, e.fullCompletion, e.replay, e.postgame, e.postgameEndDate,
                       e.updatedAt, e.createdAt)
            FROM Experience e JOIN e.platform p
            WHERE e.userId = :userId
            """;

    // Lists fetch the (eager) platform in the same query instead of one extra select per distinct platform.
    @EntityGraph(attributePaths = "platform")
    List<Experience> findAllByGameIdAndUserId(Long gameId, Long userId);
    @EntityGraph(attributePaths = "platform")
    Optional<Experience> findByIdAndUserId(Long id, Long userId);

    /** The runs of a base game's library DLCs, without the DLCs that have a link of their own on {@code platform}. */
    @EntityGraph(attributePaths = "platform")
    @Query("""
            SELECT e FROM Experience e JOIN Game g ON g.id = e.gameId
            WHERE e.userId = :userId AND g.userId = :userId AND g.parentGame.id = :baseGameId
              AND g.reviewStatus = com.estebanmm13.pytra_api.games.model.ReviewStatus.CONFIRMED
              AND NOT EXISTS (SELECT l.id FROM GamePlatformLink l WHERE l.game.id = g.id AND l.platform = :platform)
            """)
    List<Experience> findUnlinkedDlcRuns(@Param("userId") Long userId, @Param("baseGameId") Long baseGameId,
                                         @Param("platform") ExternalPlatform platform);
    /**
     * Every all-time aggregate of the stats summary in one round trip. SUM(CASE ...) of an empty set is null,
     * hence the COALESCE; the rating sum stays null when no run is rated (same as a plain SUM).
     */
    @Query("""
            SELECT COUNT(e) AS experienceCount,
                   COALESCE(SUM(e.hours), 0.0) AS hoursSum,
                   COALESCE(SUM(CASE WHEN e.platinum = true THEN 1 ELSE 0 END), 0) AS platinumCount,
                   COALESCE(SUM(CASE WHEN e.fullCompletion = true THEN 1 ELSE 0 END), 0) AS fullCompletionCount,
                   COALESCE(SUM(CASE WHEN e.replay = true THEN 1 ELSE 0 END), 0) AS replayCount,
                   COALESCE(SUM(CASE WHEN e.status = com.estebanmm13.pytra_api.experiences.model.ExperienceStatus.COMPLETADO
                                     THEN 1 ELSE 0 END), 0) AS completedCount,
                   COALESCE(SUM(CASE WHEN e.status = com.estebanmm13.pytra_api.experiences.model.ExperienceStatus.ABANDONADO
                                     THEN 1 ELSE 0 END), 0) AS abandonedCount,
                   COALESCE(SUM(CASE WHEN e.status = com.estebanmm13.pytra_api.experiences.model.ExperienceStatus.PROBADO
                                     THEN 1 ELSE 0 END), 0) AS triedCount,
                   COALESCE(SUM(CASE WHEN e.status = com.estebanmm13.pytra_api.experiences.model.ExperienceStatus.EN_CURSO
                                       OR (e.status = com.estebanmm13.pytra_api.experiences.model.ExperienceStatus.COMPLETADO
                                           AND e.postgame = true)
                                     THEN 1 ELSE 0 END), 0) AS inProgressCount,
                   SUM(e.rating) AS ratingSum,
                   COUNT(e.rating) AS ratedCount
            FROM Experience e
            WHERE e.userId = :userId
            """)
    ExperienceTotals totalsByUserId(@Param("userId") Long userId);
    @EntityGraph(attributePaths = "platform")
    List<Experience> findAllByUserId(Long userId);
    /** See {@link #STATS_RUNS}: without texts, not to be saved. */
    @Query(STATS_RUNS)
    List<Experience> findStatsRunsByUserId(@Param("userId") Long userId);
    /** See {@link #STATS_RUNS}: without texts, not to be saved. */
    @Query(STATS_RUNS + " AND e.status IN :statuses")
    List<Experience> findStatsRunsByUserIdAndStatusIn(@Param("userId") Long userId,
                                                      @Param("statuses") Collection<ExperienceStatus> statuses);
    /** See {@link #STATS_RUNS}: without texts, not to be saved. */
    @Query(STATS_RUNS + " AND e.rating IS NOT NULL ORDER BY e.rating DESC")
    List<Experience> findRatedStatsRunsByUserId(@Param("userId") Long userId);

    /**
     * A page of the all-time runs list, newest first: by the run's start (its end when it has no start), the
     * runs without dates last, then the newest created. Reads only the row's columns (no texts) and serves
     * the page from the index {@code ix_experiences_user_played} (V49) without sorting every run.
     */
    @Query("""
            SELECT new com.estebanmm13.pytra_api.stats.dto.RunListItemDto(
                       e.id, e.gameId, g.name, g.coverImageUrl, e.runLabel, e.status, e.hours, e.rating,
                       e.platinum, e.fullCompletion, e.postgame, e.startDate, e.endDate, e.year)
            FROM Experience e JOIN Game g ON g.id = e.gameId
            WHERE e.userId = :userId
            ORDER BY COALESCE(e.startDate, e.endDate) DESC NULLS LAST, e.id DESC
            """)
    List<RunListItemDto> findRunListPageNewestFirst(@Param("userId") Long userId, Pageable page);

    /** {@link #findRunListPageNewestFirst} the other way round; the runs without dates stay last. */
    @Query("""
            SELECT new com.estebanmm13.pytra_api.stats.dto.RunListItemDto(
                       e.id, e.gameId, g.name, g.coverImageUrl, e.runLabel, e.status, e.hours, e.rating,
                       e.platinum, e.fullCompletion, e.postgame, e.startDate, e.endDate, e.year)
            FROM Experience e JOIN Game g ON g.id = e.gameId
            WHERE e.userId = :userId
            ORDER BY COALESCE(e.startDate, e.endDate) ASC NULLS LAST, e.id ASC
            """)
    List<RunListItemDto> findRunListPageOldestFirst(@Param("userId") Long userId, Pageable page);

    long countByUserId(Long userId);

    /** Hours and rating totals of the user's runs, one row per game. */
    @Query("""
            SELECT new com.estebanmm13.pytra_api.experiences.repository.GameRunTotals(
                       e.gameId, COALESCE(SUM(e.hours), 0.0), SUM(e.rating), COUNT(e.rating))
            FROM Experience e
            WHERE e.userId = :userId
            GROUP BY e.gameId
            """)
    List<GameRunTotals> totalsGroupedByGameId(@Param("userId") Long userId);

    @Query("SELECT e.gameId, COALESCE(SUM(e.hours), 0.0) FROM Experience e WHERE e.userId = :userId GROUP BY e.gameId")
    List<Object[]> sumHoursGroupedByGameId(@Param("userId") Long userId);
}
