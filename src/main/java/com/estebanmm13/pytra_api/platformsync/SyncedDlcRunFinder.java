package com.estebanmm13.pytra_api.platformsync;

import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.games.model.ExternalPlatform;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.GameCategory;
import com.estebanmm13.pytra_api.games.model.GamePlatformLink;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Finds the DLC run that the play of a linked base game belongs to. Steam and PSN report a DLC's play as part
 * of its base game, so the only hint is what the user has in progress: when the base game is not being played
 * on the link's platform and exactly one run of its DLCs is, the play is that DLC's. An untouched run the sync
 * created ("Importado de …") does not mean that the base game is being played. In any other case there is no
 * telling them apart and the play stays on the base game.
 *
 * <p>Android is left out: its reset takes the hours back from the link's own run.
 */
@Component
@RequiredArgsConstructor
public class SyncedDlcRunFinder {

    private static final Set<ExternalPlatform> PLATFORMS =
            EnumSet.of(ExternalPlatform.STEAM, ExternalPlatform.PSN_PS4, ExternalPlatform.PSN_PS5);

    private final ExperienceRepository experienceRepository;
    private final GameRepository gameRepository;

    /** A DLC whose hours the sync counts at the moment, through its base game's link. */
    public record DlcLink(Long dlcGameId, GamePlatformLink link) {
    }

    public Optional<Experience> findFor(GamePlatformLink link) {
        Game game = link.getGame();
        if (!PLATFORMS.contains(link.getPlatform())
                || game.getReviewStatus() != ReviewStatus.CONFIRMED
                || game.getCategory() != GameCategory.SINGLEPLAYER) {
            return Optional.empty();
        }
        ImportedRunSource source = ImportedRunSource.of(link.getPlatform());
        List<Experience> dlcRuns = experienceRepository
                .findUnlinkedDlcRuns(link.getUserId(), game.getId(), link.getPlatform()).stream()
                .filter(run -> run.isBeingPlayed() && source.isOnPlatform(run))
                .toList();
        if (dlcRuns.size() != 1) {
            return Optional.empty();
        }
        boolean playingBaseGame = experienceRepository
                .findAllByGameIdAndUserId(game.getId(), link.getUserId()).stream()
                .anyMatch(run -> run.isBeingPlayed() && source.isOnPlatform(run) && !source.isUntouchedImportedRun(run));
        return playingBaseGame ? Optional.empty() : Optional.of(dlcRuns.getFirst());
    }

    /** {@link #findFor} over the user's links, looking only at the games that have DLCs. */
    public List<DlcLink> findAll(Long userId, Collection<GamePlatformLink> links) {
        Set<Long> baseGameIds = gameRepository.findBaseGameIdsByUserId(userId);
        List<DlcLink> result = new ArrayList<>();
        for (GamePlatformLink link : links) {
            if (baseGameIds.contains(link.getGame().getId())) {
                findFor(link).ifPresent(run -> result.add(new DlcLink(run.getGameId(), link)));
            }
        }
        return result;
    }
}
