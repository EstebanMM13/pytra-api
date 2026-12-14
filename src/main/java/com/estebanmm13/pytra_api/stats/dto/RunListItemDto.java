package com.estebanmm13.pytra_api.stats.dto;

import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One run of the all-time runs list: only what a row shows (no texts), read straight from the database
 * by {@code ExperienceRepository.findRunListPage}.
 *
 * @param year the run's own year field (null when it only has dates)
 */
public record RunListItemDto(
        Long experienceId,
        Long gameId,
        String gameName,
        String coverImageUrl,
        String runLabel,
        ExperienceStatus status,
        Double hours,
        BigDecimal rating,
        Boolean platinum,
        Boolean fullCompletion,
        Boolean postgame,
        LocalDate startDate,
        LocalDate endDate,
        Integer year) {
}
