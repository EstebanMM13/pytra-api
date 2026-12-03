package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.diary.repository.DiaryEntryGameRepository;
import com.estebanmm13.pytra_api.experiences.model.OnlinePlaytime;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceTotals;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRepository;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeTotals;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GameLabel;
import com.estebanmm13.pytra_api.games.repository.GameParentRow;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.games.repository.GameSagaRow;
import com.estebanmm13.pytra_api.games.repository.SagaRepository;
import com.estebanmm13.pytra_api.stats.dto.MostPlayedGameDto;
import com.estebanmm13.pytra_api.stats.dto.SagaStatDto;
import com.estebanmm13.pytra_api.stats.repository.YearNoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Game 2 is a DLC of game 1: in game rankings its hours count for game 1 and it never appears on its own. */
class StatsServiceImplDlcTest {

    private static final Long USER_ID = 7L;

    private final GameRepository gameRepository = mock(GameRepository.class);
    private final ExperienceRepository experienceRepository = mock(ExperienceRepository.class);
    private final OnlinePlaytimeRepository onlinePlaytimeRepository = mock(OnlinePlaytimeRepository.class);
    private final StatsServiceImpl service = new StatsServiceImpl(gameRepository, mock(SagaRepository.class),
            experienceRepository, onlinePlaytimeRepository, mock(YearNoteRepository.class),
            mock(DiaryEntryGameRepository.class));

    @BeforeEach
    void stubGames() {
        when(gameRepository.findLabelsByUserId(USER_ID)).thenReturn(List.of(
                new GameLabel(1L, "Outer Wilds", null), new GameLabel(2L, "Echoes of the Eye", null),
                new GameLabel(3L, "Celeste", null)));
        when(gameRepository.findParentRowsByUserId(USER_ID)).thenReturn(List.of(new GameParentRow(2L, 1L)));
    }

    @Test
    void mostPlayedSingleplayerAddsTheDlcHoursToItsBaseGame() {
        when(experienceRepository.sumHoursGroupedByGameId(USER_ID)).thenReturn(List.of(
                new Object[]{1L, 10.0}, new Object[]{2L, 6.0}, new Object[]{3L, 12.0}));

        assertThat(service.getMostPlayedSingleplayer(USER_ID, 10))
                .extracting(MostPlayedGameDto::getGameId, MostPlayedGameDto::getGameName, MostPlayedGameDto::getTotalHours)
                .containsExactly(tuple(1L, "Outer Wilds", 16.0), tuple(3L, "Celeste", 12.0));
    }

    @Test
    void mostPlayedOnlineAddsTheDlcHoursToItsBaseGameAndReordersByTheSum() {
        when(onlinePlaytimeRepository.findAllByUserIdOrderByTotalHoursDesc(USER_ID)).thenReturn(List.of(
                OnlinePlaytime.builder().gameId(3L).totalHours(22.0).build(),
                OnlinePlaytime.builder().gameId(2L).totalHours(20.0).build(),
                OnlinePlaytime.builder().gameId(1L).totalHours(5.0).build()));

        assertThat(service.getMostPlayedOnline(USER_ID, 10))
                .extracting(MostPlayedGameDto::getGameId, MostPlayedGameDto::getTotalHours)
                .containsExactly(tuple(1L, 25.0), tuple(3L, 22.0));
    }

    @Test
    void sagaStatsCountTheBaseGameOnceWithTheDlcHours() {
        when(gameRepository.findSagaRowsByUserIdAndReviewStatus(USER_ID, ReviewStatus.CONFIRMED)).thenReturn(List.of(
                new GameSagaRow(1L, 9L, "Outer"), new GameSagaRow(2L, 9L, "Outer"), new GameSagaRow(3L, null, null)));
        when(experienceRepository.sumHoursGroupedByGameId(USER_ID)).thenReturn(List.of(
                new Object[]{1L, 10.0}, new Object[]{2L, 6.0}, new Object[]{3L, 12.0}));

        assertThat(service.getBySaga(USER_ID))
                .extracting(SagaStatDto::getSagaId, SagaStatDto::getGameCount, SagaStatDto::getTotalHours)
                .containsExactly(tuple(9L, 1L, 16.0), tuple(null, 1L, 12.0));
    }

    @Test
    void summaryCountsBaseGamesOnly() {
        when(gameRepository.countByUserIdAndReviewStatus(USER_ID, ReviewStatus.CONFIRMED)).thenReturn(3L);
        when(gameRepository.countByUserIdAndReviewStatusAndParentGameIsNotNull(USER_ID, ReviewStatus.CONFIRMED))
                .thenReturn(1L);
        when(experienceRepository.totalsByUserId(USER_ID)).thenReturn(mock(ExperienceTotals.class));
        when(onlinePlaytimeRepository.totalsByUserId(USER_ID)).thenReturn(mock(OnlinePlaytimeTotals.class));

        assertThat(service.getSummary(USER_ID).getTotalGames()).isEqualTo(2);
    }
}
