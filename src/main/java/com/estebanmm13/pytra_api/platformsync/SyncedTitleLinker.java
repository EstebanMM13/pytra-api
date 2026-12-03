package com.estebanmm13.pytra_api.platformsync;

import com.estebanmm13.pytra_api.error.DuplicateResourceException;
import com.estebanmm13.pytra_api.error.ResourceNotFoundException;
import com.estebanmm13.pytra_api.games.model.ExternalPlatform;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.GamePlatformLink;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GamePlatformLinkRepository;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * Links a synced title to a library game the user picks, for titles the sync's name match missed (PSN sends
 * English names; the user may have renamed the game). The link keeps the title's playtime at that moment as
 * its baseline, so only play after it is added: hours already in the game are never counted twice.
 *
 * <p>Must run inside the caller's transaction, under the sync guard.
 */
@Component
@RequiredArgsConstructor
public class SyncedTitleLinker {

    private final GamePlatformLinkRepository gamePlatformLinkRepository;
    private final GameRepository gameRepository;

    /**
     * A title of the platform library, with its playtime right now.
     *
     * @param psnConceptId null for Steam
     */
    public record SyncedTitle(ExternalPlatform platform, String externalId, long playtimeMinutes,
                              Instant lastPlayedAt, Long psnConceptId) {
    }

    /**
     * Moves the pending game's links on {@code platforms} to the library game {@code targetGameId}, each with
     * the baseline of its last sync, and deletes the placeholder when no link of another platform is left.
     *
     * @throws ResourceNotFoundException  the pending game has no link on {@code platforms}, or the target is
     *                                    not a confirmed game of the user
     * @throws DuplicateResourceException the target already has a link on one of those platforms
     */
    public Game linkPending(Long userId, Long pendingGameId, Long targetGameId, Set<ExternalPlatform> platforms) {
        Game pending = gameRepository.findByIdAndUserId(pendingGameId, userId)
                .filter(game -> game.getReviewStatus() == ReviewStatus.PENDING_REVIEW)
                .orElseThrow(() -> new ResourceNotFoundException("Pending game not found"));
        List<GamePlatformLink> links = gamePlatformLinkRepository.findAllByUserIdAndGameId(userId, pendingGameId);
        List<GamePlatformLink> moving = links.stream()
                .filter(link -> platforms.contains(link.getPlatform()))
                .toList();
        if (moving.isEmpty()) {
            throw new ResourceNotFoundException("Pending game not found");
        }
        Game target = libraryGame(userId, targetGameId);
        // Every platform checked before anything moves: a conflict leaves the pending game as it was.
        moving.forEach(link -> requirePlatformFree(userId, target, link.getPlatform()));

        for (GamePlatformLink link : moving) {
            link.setGame(target);
            // The placeholder never had runs; the sync picks the target's run on the next delta.
            link.setExperienceId(null);
        }
        if (moving.size() == links.size()) {
            // Links reference games ON DELETE CASCADE: the moved links are written first, so the delete
            // cannot take them along.
            gamePlatformLinkRepository.flush();
            gameRepository.delete(pending);
        }
        return target;
    }

    /**
     * Links {@code title} to the library game {@code targetGameId} with its current playtime as the baseline.
     *
     * @throws ResourceNotFoundException  the target is not a confirmed game of the user
     * @throws DuplicateResourceException the title is already linked, or the target already has a link on its
     *                                    platform
     */
    public Game linkTitle(Long userId, Long targetGameId, SyncedTitle title) {
        Game target = libraryGame(userId, targetGameId);
        if (gamePlatformLinkRepository.findByUserIdAndPlatformAndExternalId(userId, title.platform(),
                title.externalId()).isPresent()) {
            throw new DuplicateResourceException("Title already linked");
        }
        requirePlatformFree(userId, target, title.platform());
        gamePlatformLinkRepository.save(GamePlatformLink.builder()
                .userId(userId)
                .game(target)
                .platform(title.platform())
                .externalId(title.externalId())
                .lastSyncedPlaytimeMinutes(title.playtimeMinutes())
                .lastSyncedAt(LocalDateTime.now())
                .lastPlayedAt(title.lastPlayedAt())
                .psnConceptId(title.psnConceptId())
                .build());
        return target;
    }

    private Game libraryGame(Long userId, Long gameId) {
        return gameRepository.findByIdAndUserId(gameId, userId)
                .filter(game -> game.getReviewStatus() == ReviewStatus.CONFIRMED)
                .orElseThrow(() -> new ResourceNotFoundException("Game not found"));
    }

    /** One link per game and platform (unique index): a second title of the same console is refused. */
    private void requirePlatformFree(Long userId, Game target, ExternalPlatform platform) {
        if (gamePlatformLinkRepository.findByUserIdAndGameIdAndPlatform(userId, target.getId(), platform).isPresent()) {
            throw new DuplicateResourceException("Game already linked on this platform");
        }
    }
}
