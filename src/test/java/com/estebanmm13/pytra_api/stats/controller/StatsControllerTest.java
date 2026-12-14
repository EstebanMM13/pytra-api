package com.estebanmm13.pytra_api.stats.controller;

import com.estebanmm13.pytra_api.auth.security.CurrentUserResolver;
import com.estebanmm13.pytra_api.error.GlobalExceptionHandler;
import com.estebanmm13.pytra_api.stats.dto.ActivityStatsDto;
import com.estebanmm13.pytra_api.stats.dto.DeveloperStatsDto;
import com.estebanmm13.pytra_api.stats.dto.GameRankingsDto;
import com.estebanmm13.pytra_api.stats.dto.GenreStatDto;
import com.estebanmm13.pytra_api.stats.dto.ReleaseEraStatsDto;
import com.estebanmm13.pytra_api.stats.dto.SagaStatDto;
import com.estebanmm13.pytra_api.stats.service.RunListService;
import com.estebanmm13.pytra_api.stats.service.StatsInsightsService;
import com.estebanmm13.pytra_api.stats.service.StatsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Docker-free controller checks (standalone MockMvc, mocked services) for the optional year and range params. */
class StatsControllerTest {

    private static final Long USER_ID = 6L;

    private final StatsService statsService = mock(StatsService.class);
    private final StatsInsightsService insightsService = mock(StatsInsightsService.class);
    private final CurrentUserResolver currentUserResolver = mock(CurrentUserResolver.class);
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new StatsController(statsService, insightsService, mock(RunListService.class), currentUserResolver))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        when(currentUserResolver.getCurrentUserId()).thenReturn(USER_ID);
    }

    @Test
    void bySagaPassesTheYearOrNull() throws Exception {
        when(statsService.getBySaga(USER_ID, 2025)).thenReturn(List.of(new SagaStatDto(1L, "Zelda", 1, 10.0)));
        when(statsService.getBySaga(USER_ID, null)).thenReturn(List.of(new SagaStatDto(1L, "Zelda", 2, 30.0)));

        mockMvc.perform(get("/api/v1/stats/by-saga").param("year", "2025"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].totalHours").value(10.0));
        mockMvc.perform(get("/api/v1/stats/by-saga"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].totalHours").value(30.0));
    }

    @Test
    void byGenrePassesTheYearOrNull() throws Exception {
        when(statsService.getByGenre(USER_ID, 2025)).thenReturn(List.of(new GenreStatDto(5L, "RPG", 1, 10.0)));
        when(statsService.getByGenre(USER_ID, null)).thenReturn(List.of(new GenreStatDto(5L, "RPG", 2, 30.0)));

        mockMvc.perform(get("/api/v1/stats/by-genre").param("year", "2025"))
                .andExpect(jsonPath("$[0].gameCount").value(1));
        mockMvc.perform(get("/api/v1/stats/by-genre"))
                .andExpect(jsonPath("$[0].gameCount").value(2));
    }

    @Test
    void studiosAndErasPassTheYearOrNull() throws Exception {
        DeveloperStatsDto empty = new DeveloperStatsDto(2, List.of(), List.of());
        when(insightsService.getDevelopers(USER_ID, 0, 2, 2025)).thenReturn(empty);
        when(insightsService.getDevelopers(USER_ID, 10, 2, null)).thenReturn(empty);
        when(insightsService.getPublishers(USER_ID, 0, 2, 2025)).thenReturn(empty);
        when(insightsService.getPublishers(USER_ID, 10, 2, null)).thenReturn(empty);
        ReleaseEraStatsDto eras = new ReleaseEraStatsDto(List.of(), List.of(), 0);
        when(insightsService.getReleaseEras(USER_ID, 2025)).thenReturn(eras);
        when(insightsService.getReleaseEras(USER_ID, null)).thenReturn(eras);

        mockMvc.perform(get("/api/v1/stats/by-developer").param("limit", "0").param("year", "2025"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.minRatedGames").value(2));
        mockMvc.perform(get("/api/v1/stats/by-developer")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/stats/by-publisher").param("limit", "0").param("year", "2025"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.minRatedGames").value(2));
        mockMvc.perform(get("/api/v1/stats/by-publisher")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/stats/by-release-era").param("year", "2025"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.undatedGameCount").value(0));
        mockMvc.perform(get("/api/v1/stats/by-release-era")).andExpect(status().isOk());

        verify(insightsService).getDevelopers(USER_ID, 0, 2, 2025);
        verify(insightsService).getDevelopers(USER_ID, 10, 2, null);
        verify(insightsService).getPublishers(USER_ID, 0, 2, 2025);
        verify(insightsService).getPublishers(USER_ID, 10, 2, null);
        verify(insightsService).getReleaseEras(USER_ID, 2025);
        verify(insightsService).getReleaseEras(USER_ID, null);
    }

    @Test
    void gameRankingsPassTheYearOrNull() throws Exception {
        GameRankingsDto rankings = new GameRankingsDto(List.of(), List.of(), List.of(), List.of(), List.of());
        when(insightsService.getGameRankings(USER_ID, 50, 2025)).thenReturn(rankings);
        when(insightsService.getGameRankings(USER_ID, 50, null)).thenReturn(rankings);

        mockMvc.perform(get("/api/v1/stats/game-rankings").param("year", "2025"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mostReplayed").isArray());
        mockMvc.perform(get("/api/v1/stats/game-rankings"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mostReplayed").isArray());

        verify(insightsService).getGameRankings(USER_ID, 50, 2025);
        verify(insightsService).getGameRankings(USER_ID, 50, null);
    }

    @Test
    void activityKeepsTheYearByDefaultAndCoversTheLastTwelveMonthsWithRangeLast12() throws Exception {
        when(insightsService.getActivity(USER_ID, null)).thenReturn(activity(2026, "2026-01-01", "2026-12-31"));
        when(insightsService.getLastTwelveMonthsActivity(USER_ID)).thenReturn(activity(2026, "2025-12-01", "2026-11-30"));

        mockMvc.perform(get("/api/v1/stats/activity"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.year").value(2026))
                .andExpect(jsonPath("$.from").value("2026-01-01"));
        mockMvc.perform(get("/api/v1/stats/activity").param("range", "last12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2025-12-01"))
                .andExpect(jsonPath("$.to").value("2026-11-30"));
    }

    @Test
    void activityRejectsAnUnknownRangeOrARangeWithAYear() throws Exception {
        mockMvc.perform(get("/api/v1/stats/activity").param("range", "last24"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/stats/activity").param("range", "last12").param("year", "2025"))
                .andExpect(status().isBadRequest());

        verify(insightsService, never()).getLastTwelveMonthsActivity(any());
        verify(insightsService, never()).getActivity(any(), anyInt());
    }

    private static ActivityStatsDto activity(int year, String from, String to) {
        return new ActivityStatsDto(year, 0, 0, List.of(), ActivityStatsDto.Streak.NONE, ActivityStatsDto.Streak.NONE,
                List.of(), LocalDate.parse(from), LocalDate.parse(to));
    }
}
