package com.estebanmm13.pytra_api.diary.repository;

import java.math.BigDecimal;

/**
 * Diary hours of one game in one year that were counted into its online playtime, per platform the lines
 * name ({@code platformId} null for lines that name none).
 */
public record OnlineDiaryYearGameHours(Integer year, Long gameId, Long platformId, BigDecimal hours) {

    /** Hours of lines that name no platform. */
    public OnlineDiaryYearGameHours(Integer year, Long gameId, BigDecimal hours) {
        this(year, gameId, null, hours);
    }
}
