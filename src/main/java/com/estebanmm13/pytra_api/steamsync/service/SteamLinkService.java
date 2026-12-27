package com.estebanmm13.pytra_api.steamsync.service;

import com.estebanmm13.pytra_api.steamsync.dto.SteamStatusDto;
import com.estebanmm13.pytra_api.steamsync.model.SteamLink;

public interface SteamLinkService {
    String createLinkState(Long userId);
    Long consumeLinkState(String rawToken);
    /** One-time code that lets {@code userId}, and nobody else, confirm the link with the verified Steam account. */
    String createLinkCode(Long userId, String steamId64);
    /** Consumes a code of {@link #createLinkCode} for the signed-in user and returns its Steam account. */
    String consumeLinkCode(Long userId, String rawCode);
    SteamLink upsertLink(Long userId, String steamId64, String personaName);
    SteamStatusDto getStatus(Long userId);
    void unlink(Long userId);
}
