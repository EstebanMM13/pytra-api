package com.estebanmm13.pytra_api.steamsync.dto;

import jakarta.validation.constraints.NotBlank;

/** The {@code linkCode} the Steam callback sent to the client. */
public record SteamLinkCompleteRequestDto(@NotBlank String code) {
}
