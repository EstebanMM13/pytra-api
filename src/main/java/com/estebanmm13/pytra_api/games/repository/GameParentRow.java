package com.estebanmm13.pytra_api.games.repository;

/** A DLC and its base game, as a projection. */
public record GameParentRow(Long gameId, Long parentGameId) {
}
