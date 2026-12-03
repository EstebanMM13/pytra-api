package com.estebanmm13.pytra_api.diary.repository;

import java.time.LocalDate;

/** One diary day on which a game was logged. */
public record GamePlayedDay(Long gameId, LocalDate day) {
}
