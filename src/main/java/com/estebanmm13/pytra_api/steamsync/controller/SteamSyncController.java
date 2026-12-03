package com.estebanmm13.pytra_api.steamsync.controller;

import com.estebanmm13.pytra_api.auth.security.AuthenticatedUser;
import com.estebanmm13.pytra_api.auth.security.CurrentUserResolver;
import com.estebanmm13.pytra_api.games.dto.game.GameRequestDto;
import com.estebanmm13.pytra_api.games.dto.game.GameResponseDto;
import com.estebanmm13.pytra_api.steamsync.dto.SteamIgnoredAppDto;
import com.estebanmm13.pytra_api.steamsync.dto.SteamPendingGameDto;
import com.estebanmm13.pytra_api.steamsync.dto.SteamStatusDto;
import com.estebanmm13.pytra_api.steamsync.dto.SteamSyncResultDto;
import com.estebanmm13.pytra_api.steamsync.service.SteamLinkService;
import com.estebanmm13.pytra_api.steamsync.service.SteamSyncService;
import com.estebanmm13.pytra_api.platformsync.dto.LinkToGameRequestDto;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Errors use {@code ApiError.message} as a stable code: 503 STEAM_NOT_CONFIGURED,
 * 404 STEAM_NOT_LINKED, 409 SYNC_IN_PROGRESS / STEAM_LINK_CHANGED, 429 STEAM_RATE_LIMITED,
 * 502 STEAM_API_KEY_REJECTED, 503 STEAM_UNAVAILABLE.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/integrations/steam")
@RequiredArgsConstructor
public class SteamSyncController {

    private final SteamSyncService steamSyncService;
    private final SteamLinkService steamLinkService;
    private final CurrentUserResolver currentUserResolver;

    @GetMapping("/status")
    public ResponseEntity<SteamStatusDto> status() {
        AuthenticatedUser currentUser = currentUserResolver.getCurrentUser();
        SteamStatusDto status = steamLinkService.getStatus(currentUser.getUserId());
        return ResponseEntity.ok(currentUser.isDemo() ? redactForDemo(status) : status);
    }

    /** The demo account is public: hide which Steam account is linked to it (id and persona name). */
    private static SteamStatusDto redactForDemo(SteamStatusDto status) {
        return new SteamStatusDto(status.linked(), null, null, status.lastSyncAt(), status.configured(),
                status.linkedGamesCount(), status.pendingCount(), status.ignoredCount(), status.enrichment());
    }

    @DeleteMapping("/link")
    public ResponseEntity<Void> unlink() {
        steamLinkService.unlink(currentUserResolver.getCurrentUserId());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/sync")
    public ResponseEntity<SteamSyncResultDto> sync() {
        return ResponseEntity.ok(steamSyncService.sync(currentUserResolver.getCurrentUserId()));
    }

    @GetMapping("/pending")
    public ResponseEntity<List<SteamPendingGameDto>> getPending() {
        return ResponseEntity.ok(steamSyncService.getPending(currentUserResolver.getCurrentUserId()));
    }

    @PutMapping("/pending/{gameId}/confirm")
    public ResponseEntity<GameResponseDto> confirmPending(
            @PathVariable Long gameId,
            @Valid @RequestBody GameRequestDto gameRequestDto) {
        return ResponseEntity.ok(steamSyncService.confirmPending(gameId, gameRequestDto, currentUserResolver.getCurrentUserId()));
    }

    @PutMapping("/pending/{gameId}/ignore")
    public ResponseEntity<Void> ignorePending(@PathVariable Long gameId) {
        steamSyncService.ignorePending(gameId, currentUserResolver.getCurrentUserId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/ignored")
    public ResponseEntity<List<SteamIgnoredAppDto>> getIgnored() {
        return ResponseEntity.ok(steamSyncService.getIgnored(currentUserResolver.getCurrentUserId()));
    }

    /**
     * Links the pending game's Steam app to a library game the name match missed and deletes the placeholder.
     * Only play after this moment is added to that game. 404 when either game is not found, 409 when the
     * library game is already linked on that platform.
     */
    @PutMapping("/pending/{gameId}/link")
    public ResponseEntity<GameResponseDto> linkPending(
            @PathVariable Long gameId,
            @Valid @RequestBody LinkToGameRequestDto request) {
        return ResponseEntity.ok(steamSyncService.linkPending(gameId, request.gameId(), currentUserResolver.getCurrentUserId()));
    }

    /**
     * Links an ignored Steam app to a library game and takes it off the ignore list. Its current playtime is read
     * from the platform as the baseline, so only later play is added. 404 when it is no longer in the library.
     */
    @PutMapping("/ignored/{appId}/link")
    public ResponseEntity<GameResponseDto> linkIgnored(
            @PathVariable String appId,
            @Valid @RequestBody LinkToGameRequestDto request) {
        return ResponseEntity.ok(steamSyncService.linkIgnored(appId, request.gameId(), currentUserResolver.getCurrentUserId()));
    }

    @DeleteMapping("/ignored/{appId}")
    public ResponseEntity<Void> unignore(@PathVariable String appId) {
        steamSyncService.unignore(appId, currentUserResolver.getCurrentUserId());
        return ResponseEntity.noContent().build();
    }
}
