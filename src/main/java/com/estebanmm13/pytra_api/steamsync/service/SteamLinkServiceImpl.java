package com.estebanmm13.pytra_api.steamsync.service;

import com.estebanmm13.pytra_api.auth.security.TokenGenerator;
import com.estebanmm13.pytra_api.error.InvalidTokenException;
import com.estebanmm13.pytra_api.error.SteamIntegrationException;
import com.estebanmm13.pytra_api.games.model.ExternalPlatform;
import com.estebanmm13.pytra_api.games.repository.GamePlatformLinkRepository;
import com.estebanmm13.pytra_api.platformsync.EnrichmentProgress;
import com.estebanmm13.pytra_api.platformsync.PendingGameEnricher;
import com.estebanmm13.pytra_api.platformsync.PendingReviewQueue;
import com.estebanmm13.pytra_api.platformsync.PlatformLinkRemover;
import com.estebanmm13.pytra_api.steamsync.client.SteamWebApiClient;
import com.estebanmm13.pytra_api.steamsync.dto.SteamStatusDto;
import com.estebanmm13.pytra_api.steamsync.model.SteamLink;
import com.estebanmm13.pytra_api.steamsync.model.SteamLinkState;
import com.estebanmm13.pytra_api.steamsync.repository.SteamIgnoredAppRepository;
import com.estebanmm13.pytra_api.steamsync.repository.SteamLinkRepository;
import com.estebanmm13.pytra_api.steamsync.repository.SteamLinkStateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class SteamLinkServiceImpl implements SteamLinkService {

    private final SteamLinkStateRepository steamLinkStateRepository;
    private final SteamLinkRepository steamLinkRepository;
    private final SteamIgnoredAppRepository steamIgnoredAppRepository;
    private final GamePlatformLinkRepository gamePlatformLinkRepository;
    private final PendingReviewQueue pendingReviewQueue;
    private final PlatformLinkRemover platformLinkRemover;
    private final SteamWebApiClient steamWebApiClient;
    private final SteamSyncGuard steamSyncGuard;
    private final TokenGenerator tokenGenerator;
    private final PlatformTransactionManager transactionManager;
    private final PendingGameEnricher pendingGameEnricher;

    @Override
    @Transactional
    public String createLinkState(Long userId) {
        // Housekeeping piggybacked on the (rare) connect flow: states only live 10 minutes.
        steamLinkStateRepository.deleteExpired(LocalDateTime.now());

        return saveState(userId, null, Duration.ofMinutes(10));
    }

    @Override
    @Transactional
    public String createLinkCode(Long userId, String steamId64) {
        return saveState(userId, steamId64, Duration.ofMinutes(5));
    }

    private String saveState(Long userId, String steamId64, Duration ttl) {
        String rawToken = tokenGenerator.generateTokenRaw();
        steamLinkStateRepository.save(SteamLinkState.builder()
                .userId(userId)
                .tokenHash(tokenGenerator.hashToken(rawToken))
                .steamId(steamId64)
                .expiresAt(LocalDateTime.now().plus(ttl))
                .build());
        return rawToken;
    }

    @Override
    public Long consumeLinkState(String rawToken) {
        SteamLinkState state = findUsable(rawToken);
        if (state.getSteamId() != null) {
            throw invalidState();
        }
        markConsumed(state);
        return state.getUserId();
    }

    @Override
    public String consumeLinkCode(Long userId, String rawCode) {
        SteamLinkState state = findUsable(rawCode);
        // Someone else's code: whoever opened a link flow started by another user ends up here.
        if (state.getSteamId() == null || !state.getUserId().equals(userId)) {
            throw invalidState();
        }
        markConsumed(state);
        return state.getSteamId();
    }

    private SteamLinkState findUsable(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw invalidState();
        }
        return steamLinkStateRepository.findByTokenHash(tokenGenerator.hashToken(rawToken))
                .filter(state -> !state.getExpiresAt().isBefore(LocalDateTime.now()))
                .filter(state -> state.getConsumedAt() == null)
                .orElseThrow(SteamLinkServiceImpl::invalidState);
    }

    /** Conditional UPDATE: two concurrent requests with the same token cannot both pass. */
    private void markConsumed(SteamLinkState state) {
        if (steamLinkStateRepository.markConsumed(state.getId(), LocalDateTime.now()) != 1) {
            throw invalidState();
        }
    }

    private static InvalidTokenException invalidState() {
        return new InvalidTokenException("Invalid Steam link state");
    }

    /**
     * Links (or re-links) the user's Steam account.
     *
     * <p>Switching to a DIFFERENT Steam account resets every Steam baseline, so it takes the sync
     * guard (held until the transaction commits): it must never interleave with a running sync.
     *
     * @throws SteamIntegrationException ACCOUNT_ALREADY_LINKED if another Pytra user owns that Steam
     *                                   account, SYNC_IN_PROGRESS if switching while a sync runs
     */
    @Override
    public SteamLink upsertLink(Long userId, String steamId64, String personaName) {
        boolean switchingAccount = steamLinkRepository.findByUserId(userId)
                .map(link -> !link.getSteamId().equals(steamId64))
                .orElse(false);
        if (!switchingAccount) {
            return transactionTemplate().execute(status -> doUpsertLink(userId, steamId64, personaName));
        }
        return steamSyncGuard.runExclusive(userId,
                () -> transactionTemplate().execute(status -> doUpsertLink(userId, steamId64, personaName)));
    }

    private SteamLink doUpsertLink(Long userId, String steamId64, String personaName) {
        steamLinkRepository.findBySteamId(steamId64)
                .filter(link -> !link.getUserId().equals(userId))
                .ifPresent(link -> {
                    throw SteamIntegrationException.accountAlreadyLinked();
                });

        Optional<SteamLink> existing = steamLinkRepository.findByUserId(userId);
        SteamLink steamLink = existing.orElseGet(() -> SteamLink.builder().userId(userId).build());

        if (existing.isPresent() && !existing.get().getSteamId().equals(steamId64)) {
            // Different Steam account: the old baselines belong to another library.
            resetSteamData(userId);
            steamLink.setLastSyncAt(null);
        }

        steamLink.setSteamId(steamId64);
        steamLink.setPersonaName(personaName);
        steamLink.setLinkedAt(LocalDateTime.now());

        // Flush now so a concurrent link of the same Steam account fails here (unique steam_id).
        return steamLinkRepository.saveAndFlush(steamLink);
    }

    @Override
    public SteamStatusDto getStatus(Long userId) {
        boolean configured = steamWebApiClient.isConfigured();
        // Counted even when unlinked: unlink clears all three, so they read 0 rather than null.
        long linkedGames = gamePlatformLinkRepository.countByUserIdAndPlatform(userId, ExternalPlatform.STEAM);
        long pending = pendingReviewQueue.countPending(userId, SteamSyncServiceImpl.STEAM_PLATFORMS, true);
        long ignored = steamIgnoredAppRepository.countByUserId(userId);
        EnrichmentProgress enrichment = pendingGameEnricher.progress(userId);
        return steamLinkRepository.findByUserId(userId)
                .map(link -> new SteamStatusDto(true, link.getSteamId(), link.getPersonaName(), link.getLastSyncAt(),
                        configured, linkedGames, pending, ignored, enrichment))
                .orElseGet(() -> new SteamStatusDto(false, null, null, null, configured, linkedGames, pending, ignored,
                        enrichment));
    }

    /**
     * Removes the Steam link. Confirmed games keep everything (their hours, experiences and
     * online playtime are the user's data now); only their STEAM links go away, so a later
     * re-link starts from fresh baselines and never re-imports hours. Steam-only placeholders
     * still pending review and the ignore list are deleted: they only made sense for that account.
     */
    @Override
    public void unlink(Long userId) {
        // Guard held until the transaction has committed (a @Transactional method would release first).
        steamSyncGuard.runExclusive(userId, () -> transactionTemplate().execute(status -> {
            SteamLink steamLink = steamLinkRepository.findByUserId(userId)
                    .orElseThrow(SteamIntegrationException::notLinked);
            resetSteamData(userId);
            steamLinkRepository.delete(steamLink);
            return null;
        }));
    }

    private TransactionTemplate transactionTemplate() {
        return new TransactionTemplate(transactionManager);
    }

    /** Pending placeholders PSN also links are kept, see {@link PlatformLinkRemover}. */
    private void resetSteamData(Long userId) {
        platformLinkRemover.removeLinks(userId, SteamSyncServiceImpl.STEAM_PLATFORMS,
                gamePlatformLinkRepository.findAllByUserIdAndPlatformWithGame(userId, ExternalPlatform.STEAM));
        steamIgnoredAppRepository.deleteAllByUserId(userId);
    }
}
