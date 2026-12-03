package com.estebanmm13.pytra_api.games.dto.game;

import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.games.dto.genre.GenreResponseDto;
import com.estebanmm13.pytra_api.games.model.GameCategory;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.platforms.dto.PlatformRefDto;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Getter
@AllArgsConstructor
public class GameResponseDto {
    private Long id;
    private String name;
    private String developer;
    private String publisher;
    private LocalDate releaseDate;
    private GameCategory category;
    private Long sagaId;
    private String sagaName;
    private String coverImageUrl;
    private ReviewStatus reviewStatus;
    private List<GenreResponseDto> genres;
    private LocalDateTime updatedAt;
    /** In the backlog ("Pendiente"). */
    private Boolean backlog;

    // Library aggregates over the game's experiences. Filled by the /games endpoints;
    // null on responses that don't compute them (Steam pending/confirm).
    private Long experienceCount;
    private Double totalHours;
    private BigDecimal bestRating;
    /** Mean of every run rating and the online rating, each once: the game's rating in the library. */
    private BigDecimal averageRating;
    private ExperienceStatus lastExperienceStatus;
    /** True when the most recent run is COMPLETADO and its postgame is still being played. */
    private Boolean lastExperiencePostgame;
    private Integer lastPlayedYear;
    /** True when any run or the game's online playtime is flagged platinum. */
    private Boolean hasPlatinum;
    /** True when any run or the online playtime is flagged 100% (every trophy/achievement obtained). */
    private Boolean hasFullCompletion;
    /**
     * Legacy enum codes of the game's platforms, distinct, in catalog order ("OTHER" for platforms the
     * old enum did not have). Kept for clients built before the catalog; new clients use platformRefs.
     */
    private List<String> platforms;
    /** Distinct catalog platforms of the game's experiences, in catalog order. */
    private List<PlatformRefDto> platformRefs;
    /** Latest endDate/startDate among the game's experiences; null when none has a date. */
    private LocalDate lastPlayedAt;
    /** Latest of lastPlayedAt and the online playtime's last session date; null when neither is known. */
    private LocalDate lastActivityAt;
    /** Base game when this game is a DLC; both null for standalone games. */
    private Long parentGameId;
    private String parentGameName;
}
