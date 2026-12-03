package com.estebanmm13.pytra_api.platformsync.dto;

import jakarta.validation.constraints.NotNull;

/** The library game a synced title is linked to by hand. */
public record LinkToGameRequestDto(@NotNull Long gameId) {
}
