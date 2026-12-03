package com.estebanmm13.pytra_api.games.repository;

import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface GameRepository extends JpaRepository<Game, Long> {
    List<Game> findAllByUserId(Long userId);
    Optional<Game> findByIdAndUserId(Long id, Long userId);
    /** The game with its saga, genres and base game in the same query: the detail response renders them. */
    @EntityGraph(attributePaths = {"saga", "genres", "parentGame"})
    Optional<Game> findWithSagaAndGenresByIdAndUserId(Long id, Long userId);
    /*
     * Name checks fold with LOWER() on both sides, exactly like the unique index ux_games_user_id_name_lower:
     * a derived IgnoreCase query uses UPPER(), which misses that index and folds some Unicode characters
     * differently, so a pre-check could pass and the insert then hit the index.
     */
    @Query("SELECT COUNT(g) > 0 FROM Game g WHERE g.userId = :userId AND LOWER(g.name) = LOWER(:name)")
    boolean existsByUserIdAndNameIgnoreCase(@Param("userId") Long userId, @Param("name") String name);
    @Query("SELECT COUNT(g) > 0 FROM Game g WHERE g.userId = :userId AND LOWER(g.name) = LOWER(:name) AND g.id <> :id")
    boolean existsByUserIdAndNameIgnoreCaseAndIdNot(@Param("userId") Long userId, @Param("name") String name,
                                                    @Param("id") Long id);
    long countByUserId(Long userId);
    long countByUserIdAndReviewStatus(Long userId, ReviewStatus reviewStatus);
    /** With saga, genres and base game in the same query: the pending queues and the Obsidian export render them. */
    @EntityGraph(attributePaths = {"saga", "genres", "parentGame"})
    List<Game> findAllByUserIdAndReviewStatus(Long userId, ReviewStatus reviewStatus);

    /** Pending games IGDB was never asked about, oldest first. */
    @Query("SELECT g.id FROM Game g WHERE g.userId = :userId AND g.reviewStatus = :reviewStatus "
            + "AND g.igdbLookupAt IS NULL ORDER BY g.id")
    List<Long> findIdsWithoutIgdbLookup(@Param("userId") Long userId, @Param("reviewStatus") ReviewStatus reviewStatus);

    /**
     * Renames a pending game only while it still has its imported, never edited name ({@code expected}).
     * A single conditional UPDATE, so a concurrent edit or confirm is never overwritten; 0 when the game
     * changed meanwhile. A name taken by another game of the user fails on the unique index.
     */
    @Modifying
    @Query("UPDATE Game g SET g.name = :newName, g.updatedAt = :now WHERE g.id = :id AND g.userId = :userId "
            + "AND g.reviewStatus = :reviewStatus AND g.name = :expected AND g.importedName = :expected")
    int renameImported(@Param("userId") Long userId, @Param("id") Long id, @Param("expected") String expected,
                       @Param("newName") String newName, @Param("reviewStatus") ReviewStatus reviewStatus,
                       @Param("now") LocalDateTime now);

    /** Bulk stamp (does not touch updated_at): IGDB was asked about these games. */
    @Modifying
    @Query("UPDATE Game g SET g.igdbLookupAt = :at WHERE g.userId = :userId AND g.id IN :ids")
    int markIgdbLookup(@Param("userId") Long userId, @Param("ids") Collection<Long> ids, @Param("at") LocalDateTime at);

    /**
     * The game, row-locked until the transaction ends (SELECT ... FOR UPDATE), so a background write
     * never interleaves with a concurrent edit of the same game.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT g FROM Game g WHERE g.id = :id AND g.userId = :userId")
    Optional<Game> findForUpdateByIdAndUserId(@Param("id") Long id, @Param("userId") Long userId);

    @Query("SELECT g.id FROM Game g WHERE g.userId = :userId AND g.reviewStatus = :reviewStatus")
    List<Long> findIdsByUserIdAndReviewStatus(@Param("userId") Long userId, @Param("reviewStatus") ReviewStatus reviewStatus);

    /** Id, name and cover of every game of the user, as a projection (no entity loading). */
    @Query("SELECT new com.estebanmm13.pytra_api.games.repository.GameLabel(g.id, g.name, g.coverImageUrl) "
            + "FROM Game g WHERE g.userId = :userId")
    List<GameLabel> findLabelsByUserId(@Param("userId") Long userId);

    /** Every game of the user in that review status with its saga, ordered by game id. */
    @Query("SELECT new com.estebanmm13.pytra_api.games.repository.GameSagaRow(g.id, s.id, s.name) "
            + "FROM Game g LEFT JOIN g.saga s WHERE g.userId = :userId AND g.reviewStatus = :reviewStatus ORDER BY g.id")
    List<GameSagaRow> findSagaRowsByUserIdAndReviewStatus(@Param("userId") Long userId,
                                                          @Param("reviewStatus") ReviewStatus reviewStatus);

    /** Every (game, genre) pair of the user's games in that review status, ordered by game id then genre id. */
    @Query("SELECT new com.estebanmm13.pytra_api.games.repository.GameGenreRow(g.id, ge.id, ge.name) "
            + "FROM Game g JOIN g.genres ge WHERE g.userId = :userId AND g.reviewStatus = :reviewStatus "
            + "ORDER BY g.id, ge.id")
    List<GameGenreRow> findGenreRowsByUserIdAndReviewStatus(@Param("userId") Long userId,
                                                            @Param("reviewStatus") ReviewStatus reviewStatus);

    /** Category, creation date and backlog flag of every game of the user in that review status. */
    @Query("SELECT new com.estebanmm13.pytra_api.games.repository.GameAddedRow(g.id, g.category, g.createdAt, g.backlog) "
            + "FROM Game g WHERE g.userId = :userId AND g.reviewStatus = :reviewStatus")
    List<GameAddedRow> findAddedRowsByUserIdAndReviewStatus(@Param("userId") Long userId,
                                                          @Param("reviewStatus") ReviewStatus reviewStatus);

    /** Developer, publisher and release date of every game of the user in that review status, ordered by game id. */
    @Query("SELECT new com.estebanmm13.pytra_api.games.repository.GameReleaseRow(g.id, g.developer, g.publisher, g.releaseDate) "
            + "FROM Game g WHERE g.userId = :userId AND g.reviewStatus = :reviewStatus ORDER BY g.id")
    List<GameReleaseRow> findReleaseRowsByUserIdAndReviewStatus(@Param("userId") Long userId,
                                                                @Param("reviewStatus") ReviewStatus reviewStatus);

    /** Every game of the user with its saga, genres and base game (DLCs) fetched in the same query. */
    @Query("SELECT DISTINCT g FROM Game g LEFT JOIN FETCH g.saga LEFT JOIN FETCH g.genres LEFT JOIN FETCH g.parentGame "
            + "WHERE g.userId = :userId ORDER BY g.id")
    List<Game> findAllByUserIdWithSagaAndGenres(@Param("userId") Long userId);

    /** True when some game (a DLC) has this game as its base game. */
    boolean existsByParentGameId(Long parentGameId);

    /** DLCs of the user in that review status (games with a base game). */
    long countByUserIdAndReviewStatusAndParentGameIsNotNull(Long userId, ReviewStatus reviewStatus);

    /** Every DLC of the user with its base game id (games without a base game are absent). */
    @Query("SELECT new com.estebanmm13.pytra_api.games.repository.GameParentRow(g.id, g.parentGame.id) "
            + "FROM Game g WHERE g.userId = :userId AND g.parentGame IS NOT NULL")
    List<GameParentRow> findParentRowsByUserId(@Param("userId") Long userId);
}
