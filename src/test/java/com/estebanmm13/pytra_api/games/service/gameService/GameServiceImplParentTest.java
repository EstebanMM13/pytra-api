package com.estebanmm13.pytra_api.games.service.gameService;

import com.estebanmm13.pytra_api.error.InvalidRequestException;
import com.estebanmm13.pytra_api.error.ResourceNotFoundException;
import com.estebanmm13.pytra_api.experiences.service.gameStats.GameExperienceStatsCalculator;
import com.estebanmm13.pytra_api.games.dto.game.GameRequestDto;
import com.estebanmm13.pytra_api.games.dto.game.GameResponseDto;
import com.estebanmm13.pytra_api.games.mapper.GameMapper;
import com.estebanmm13.pytra_api.games.mapper.GenreMapper;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.GameCategory;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.games.repository.GenreRepository;
import com.estebanmm13.pytra_api.games.repository.SagaRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A game's base game (DLCs): resolved like the saga, and only one level of confirmed games. */
class GameServiceImplParentTest {

    private static final Long USER_ID = 7L;
    private static final Long BASE_ID = 1L;
    private static final Long DLC_ID = 2L;

    private final GameRepository gameRepository = mock(GameRepository.class);
    private final GameServiceImpl service = new GameServiceImpl(gameRepository, mock(SagaRepository.class),
            mock(GenreRepository.class), new GameMapper(new GenreMapper()),
            mock(GameExperienceStatsCalculator.class));

    private final Game base = game(BASE_ID, "Outer Wilds", ReviewStatus.CONFIRMED);
    private final Game dlc = game(DLC_ID, "Echoes of the Eye", ReviewStatus.CONFIRMED);

    @Test
    void createStoresTheBaseGameAndAnswersItsIdAndName() {
        when(gameRepository.findByIdAndUserId(BASE_ID, USER_ID)).thenReturn(Optional.of(base));

        GameResponseDto response = service.create(request("Echoes of the Eye", BASE_ID), USER_ID);

        ArgumentCaptor<Game> saved = ArgumentCaptor.forClass(Game.class);
        verify(gameRepository).save(saved.capture());
        assertThat(saved.getValue().getParentGame()).isSameAs(base);
        assertThat(response.getParentGameId()).isEqualTo(BASE_ID);
        assertThat(response.getParentGameName()).isEqualTo("Outer Wilds");
    }

    @Test
    void createWithoutBaseGameIsAStandaloneGameAsBefore() {
        GameResponseDto response = service.create(request("Hades", null), USER_ID);

        ArgumentCaptor<Game> saved = ArgumentCaptor.forClass(Game.class);
        verify(gameRepository).save(saved.capture());
        assertThat(saved.getValue().getParentGame()).isNull();
        assertThat(response.getParentGameId()).isNull();
        assertThat(response.getParentGameName()).isNull();
    }

    @Test
    void aMissingOrOtherUsersBaseGameIsNotFound() {
        when(gameRepository.findByIdAndUserId(99L, USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(request("Echoes of the Eye", 99L), USER_ID))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(gameRepository, never()).save(any());
    }

    @Test
    void aPendingBaseGameIsRefused() {
        Game pending = game(BASE_ID, "Imported", ReviewStatus.PENDING_REVIEW);
        when(gameRepository.findByIdAndUserId(BASE_ID, USER_ID)).thenReturn(Optional.of(pending));

        assertInvalid(() -> service.create(request("Echoes of the Eye", BASE_ID), USER_ID),
                GameServiceImpl.PARENT_NOT_CONFIRMED);
    }

    @Test
    void aDlcCannotBeTheBaseGameOfAnotherDlc() {
        dlc.setParentGame(base);
        when(gameRepository.findByIdAndUserId(DLC_ID, USER_ID)).thenReturn(Optional.of(dlc));

        assertInvalid(() -> service.create(request("Second DLC", DLC_ID), USER_ID), GameServiceImpl.PARENT_IS_DLC);
    }

    @Test
    void updateSetsAndClearsTheBaseGame() {
        when(gameRepository.findByIdAndUserId(DLC_ID, USER_ID)).thenReturn(Optional.of(dlc));
        when(gameRepository.findByIdAndUserId(BASE_ID, USER_ID)).thenReturn(Optional.of(base));

        GameResponseDto response = service.update(DLC_ID, request("Echoes of the Eye", BASE_ID), USER_ID);
        assertThat(dlc.getParentGame()).isSameAs(base);
        assertThat(response.getParentGameName()).isEqualTo("Outer Wilds");

        // Like the saga: an update without the field makes it a standalone game again.
        service.update(DLC_ID, request("Echoes of the Eye", null), USER_ID);
        assertThat(dlc.getParentGame()).isNull();
    }

    @Test
    void aGameCannotBeItsOwnBaseGame() {
        when(gameRepository.findByIdAndUserId(BASE_ID, USER_ID)).thenReturn(Optional.of(base));

        assertInvalid(() -> service.update(BASE_ID, request("Outer Wilds", BASE_ID), USER_ID),
                GameServiceImpl.PARENT_IS_SELF);
    }

    @Test
    void aGameWithDlcsCannotBecomeADlc() {
        Game other = game(3L, "Outer Wilds 2", ReviewStatus.CONFIRMED);
        when(gameRepository.findByIdAndUserId(BASE_ID, USER_ID)).thenReturn(Optional.of(base));
        when(gameRepository.findByIdAndUserId(3L, USER_ID)).thenReturn(Optional.of(other));
        when(gameRepository.existsByParentGameId(BASE_ID)).thenReturn(true);

        assertInvalid(() -> service.update(BASE_ID, request("Outer Wilds", 3L), USER_ID),
                GameServiceImpl.GAME_HAS_DLCS);
    }

    @Test
    void aPendingGameCannotBecomeADlc() {
        Game pending = game(DLC_ID, "Imported DLC", ReviewStatus.PENDING_REVIEW);
        when(gameRepository.findByIdAndUserId(DLC_ID, USER_ID)).thenReturn(Optional.of(pending));
        when(gameRepository.findByIdAndUserId(BASE_ID, USER_ID)).thenReturn(Optional.of(base));

        assertInvalid(() -> service.update(DLC_ID, request("Imported DLC", BASE_ID), USER_ID),
                GameServiceImpl.DLC_NOT_CONFIRMED);
        assertThat(pending.getParentGame()).isNull();
    }

    private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String reason) {
        assertThatThrownBy(call)
                .isInstanceOf(InvalidRequestException.class)
                .hasMessage(GameServiceImpl.INVALID_PARENT_GAME)
                .satisfies(e -> assertThat(((InvalidRequestException) e).getFieldErrors())
                        .containsEntry("parentGameId", reason));
    }

    private static Game game(Long id, String name, ReviewStatus status) {
        return Game.builder().id(id).userId(USER_ID).name(name).category(GameCategory.SINGLEPLAYER)
                .reviewStatus(status).build();
    }

    private static GameRequestDto request(String name, Long parentGameId) {
        GameRequestDto request = new GameRequestDto();
        request.setName(name);
        request.setCategory(GameCategory.SINGLEPLAYER);
        request.setParentGameId(parentGameId);
        return request;
    }
}
