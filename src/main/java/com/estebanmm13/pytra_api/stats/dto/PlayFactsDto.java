package com.estebanmm13.pytra_api.stats.dto;

import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;

import java.math.BigDecimal;
import java.util.List;

/**
 * Compact play facts of every run and every year of counted online diary hours, so a client can filter the
 * library by the same rules as the stats breakdowns (played year, platform within a year, days to finish,
 * run length) without asking the server per filter.
 *
 * @param runs        every run of the user (pending imports included, like the run stats), by id
 * @param onlineYears one entry per game and year with counted online diary hours above 0, by game then year
 * @param onlineGames every online playtime (undated), by game
 */
public record PlayFactsDto(List<RunFact> runs, List<OnlineYear> onlineYears, List<OnlineGame> onlineGames) {

    /**
     * @param year       ExperiencePeriod#yearOf; null when the run has no year nor dates
     * @param hours      run hours (0 when unset), 2 decimals
     * @param daysToFinish calendar days from start to end of a COMPLETADO run with both dates (end not before
     *                   start), as the completion stats count them; null otherwise
     * @param hoursByYear the run's hours per year played (diary days, the rest spread from start to credits or
     *                   postgame end), oldest year first; empty when the run has no hours or no year
     * @param postgame   beaten (COMPLETADO) with its postgame still being played
     * @param rating     the run's own rating; null when unrated
     */
    public record RunFact(Long experienceId, Long gameId, Long platformId, Integer year, ExperienceStatus status,
                          double hours, Long daysToFinish, List<YearHours> hoursByYear,
                          boolean platinum, boolean fullCompletion, boolean postgame, BigDecimal rating) {
    }

    /** Hours of a run played in one year, 2 decimals. */
    public record YearHours(int year, double hours) {
    }

    /** {@code platformIds}: the platforms of the game's online playtime (empty when none), in catalog order. */
    public record OnlineYear(Long gameId, int year, List<Long> platformIds) {
    }

    /** A game's online playtime: its platforms (catalog order) and its own platinum / 100% flags. */
    public record OnlineGame(Long gameId, List<Long> platformIds, boolean platinum, boolean fullCompletion) {
    }
}
