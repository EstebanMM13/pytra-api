package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.stats.dto.*;

import java.util.List;

public interface StatsService {
    StatsSummaryDto getSummary(Long userId);
    List<YearStatDto> getByYear(Long userId);
    List<Integer> getYears(Long userId);
    YearSummaryDto getYearSummary(Long userId, int year);
    YearNoteDto upsertYearNote(Long userId, int year, YearNoteRequestDto request);
    List<InProgressExperienceDto> getInProgress(Long userId);
    /** Hours and games per saga: all time, or of {@code year} (the games played in it, with that year's hours). */
    List<SagaStatDto> getBySaga(Long userId, Integer year);

    /** Hours and games per genre: all time, or of {@code year} (the games played in it, with that year's hours). */
    List<GenreStatDto> getByGenre(Long userId, Integer year);

    default List<SagaStatDto> getBySaga(Long userId) {
        return getBySaga(userId, null);
    }

    default List<GenreStatDto> getByGenre(Long userId) {
        return getByGenre(userId, null);
    }
    List<TopRatedExperienceDto> getTopRated(Long userId, int limit);
    List<MostPlayedGameDto> getMostPlayedSingleplayer(Long userId, int limit);
    List<MostPlayedGameDto> getMostPlayedOnline(Long userId, int limit);
}
