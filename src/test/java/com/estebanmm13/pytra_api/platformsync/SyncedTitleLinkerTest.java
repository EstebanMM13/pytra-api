package com.estebanmm13.pytra_api.platformsync;

import com.estebanmm13.pytra_api.error.DuplicateResourceException;
import com.estebanmm13.pytra_api.error.ResourceNotFoundException;
import com.estebanmm13.pytra_api.games.model.ExternalPlatform;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.GamePlatformLink;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GamePlatformLinkRepository;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SyncedTitleLinkerTest {

    private static final long USER_ID = 1L;
    private static final Set<ExternalPlatform> PSN = Set.of(ExternalPlatform.PSN_PS4, ExternalPlatform.PSN_PS5);

    private final GamePlatformLinkRepository linkRepository = mock(GamePlatformLinkRepository.class);
    private final GameRepository gameRepository = mock(GameRepository.class);
    private final SyncedTitleLinker linker = new SyncedTitleLinker(linkRepository, gameRepository);

    @Test
    void pendingLinksMoveToTheLibraryGameKeepingTheirBaselineAndThePlaceholderIsDeleted() {
        Game pending = game(10L, ReviewStatus.PENDING_REVIEW);
        Game target = game(20L, ReviewStatus.CONFIRMED);
        GamePlatformLink ps4 = link(pending, ExternalPlatform.PSN_PS4, 300);
        GamePlatformLink ps5 = link(pending, ExternalPlatform.PSN_PS5, 600);
        stubGames(pending, target);
        when(linkRepository.findAllByUserIdAndGameId(USER_ID, 10L)).thenReturn(List.of(ps4, ps5));

        Game linked = linker.linkPending(USER_ID, 10L, 20L, PSN);

        assertThat(linked).isSameAs(target);
        assertThat(List.of(ps4, ps5)).allSatisfy(link -> {
            assertThat(link.getGame()).isSameAs(target);
            assertThat(link.getExperienceId()).isNull();
        });
        assertThat(ps4.getLastSyncedPlaytimeMinutes()).isEqualTo(300L);
        assertThat(ps5.getLastSyncedPlaytimeMinutes()).isEqualTo(600L);
        verify(gameRepository).delete(pending);
    }

    @Test
    void placeholderStillLinkedToAnotherPlatformIsKept() {
        Game pending = game(10L, ReviewStatus.PENDING_REVIEW);
        Game target = game(20L, ReviewStatus.CONFIRMED);
        GamePlatformLink ps5 = link(pending, ExternalPlatform.PSN_PS5, 600);
        GamePlatformLink steam = link(pending, ExternalPlatform.STEAM, 60);
        stubGames(pending, target);
        when(linkRepository.findAllByUserIdAndGameId(USER_ID, 10L)).thenReturn(List.of(ps5, steam));

        linker.linkPending(USER_ID, 10L, 20L, PSN);

        assertThat(ps5.getGame()).isSameAs(target);
        assertThat(steam.getGame()).isSameAs(pending);
        verify(gameRepository, never()).delete(any(Game.class));
    }

    @Test
    void libraryGameAlreadyLinkedOnThatPlatformIsAConflictAndNothingMoves() {
        Game pending = game(10L, ReviewStatus.PENDING_REVIEW);
        Game target = game(20L, ReviewStatus.CONFIRMED);
        GamePlatformLink ps4 = link(pending, ExternalPlatform.PSN_PS4, 300);
        GamePlatformLink ps5 = link(pending, ExternalPlatform.PSN_PS5, 600);
        stubGames(pending, target);
        when(linkRepository.findAllByUserIdAndGameId(USER_ID, 10L)).thenReturn(List.of(ps4, ps5));
        when(linkRepository.findByUserIdAndGameIdAndPlatform(USER_ID, 20L, ExternalPlatform.PSN_PS5))
                .thenReturn(Optional.of(link(target, ExternalPlatform.PSN_PS5, 900)));

        assertThatThrownBy(() -> linker.linkPending(USER_ID, 10L, 20L, PSN))
                .isInstanceOf(DuplicateResourceException.class);

        assertThat(ps4.getGame()).isSameAs(pending);
        assertThat(ps5.getGame()).isSameAs(pending);
        verify(gameRepository, never()).delete(any(Game.class));
    }

    @Test
    void targetMustBeAConfirmedGameOfTheUser() {
        Game pending = game(10L, ReviewStatus.PENDING_REVIEW);
        Game otherPending = game(20L, ReviewStatus.PENDING_REVIEW);
        stubGames(pending, otherPending);
        when(linkRepository.findAllByUserIdAndGameId(USER_ID, 10L))
                .thenReturn(List.of(link(pending, ExternalPlatform.PSN_PS5, 600)));

        assertThatThrownBy(() -> linker.linkPending(USER_ID, 10L, 20L, PSN))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> linker.linkPending(USER_ID, 10L, 99L, PSN))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void sourceMustBeAPendingGameWithALinkOnThePlatforms() {
        Game confirmed = game(10L, ReviewStatus.CONFIRMED);
        Game pendingSteamOnly = game(11L, ReviewStatus.PENDING_REVIEW);
        Game target = game(20L, ReviewStatus.CONFIRMED);
        stubGames(confirmed, pendingSteamOnly, target);
        when(linkRepository.findAllByUserIdAndGameId(USER_ID, 11L))
                .thenReturn(List.of(link(pendingSteamOnly, ExternalPlatform.STEAM, 60)));

        assertThatThrownBy(() -> linker.linkPending(USER_ID, 10L, 20L, PSN))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> linker.linkPending(USER_ID, 11L, 20L, PSN))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void titleIsLinkedWithItsCurrentPlaytimeAsBaseline() {
        Game target = game(20L, ReviewStatus.CONFIRMED);
        stubGames(target);
        Instant lastPlayed = Instant.parse("2026-11-30T20:00:00Z");

        Game linked = linker.linkTitle(USER_ID, 20L, new SyncedTitleLinker.SyncedTitle(
                ExternalPlatform.PSN_PS5, "PPSA03000_00", 600, lastPlayed, 77L));

        assertThat(linked).isSameAs(target);
        ArgumentCaptor<GamePlatformLink> saved = ArgumentCaptor.forClass(GamePlatformLink.class);
        verify(linkRepository).save(saved.capture());
        GamePlatformLink link = saved.getValue();
        assertThat(link.getUserId()).isEqualTo(USER_ID);
        assertThat(link.getGame()).isSameAs(target);
        assertThat(link.getPlatform()).isEqualTo(ExternalPlatform.PSN_PS5);
        assertThat(link.getExternalId()).isEqualTo("PPSA03000_00");
        assertThat(link.getLastSyncedPlaytimeMinutes()).isEqualTo(600L);
        assertThat(link.getLastSyncedAt()).isNotNull();
        assertThat(link.getLastPlayedAt()).isEqualTo(lastPlayed);
        assertThat(link.getPsnConceptId()).isEqualTo(77L);
    }

    @Test
    void titleAlreadyLinkedOrGameTakenOnThatPlatformIsAConflict() {
        Game target = game(20L, ReviewStatus.CONFIRMED);
        stubGames(target);
        SyncedTitleLinker.SyncedTitle title = new SyncedTitleLinker.SyncedTitle(
                ExternalPlatform.STEAM, "730", 600, null, null);

        when(linkRepository.findByUserIdAndPlatformAndExternalId(USER_ID, ExternalPlatform.STEAM, "730"))
                .thenReturn(Optional.of(link(game(30L, ReviewStatus.CONFIRMED), ExternalPlatform.STEAM, 600)));
        assertThatThrownBy(() -> linker.linkTitle(USER_ID, 20L, title)).isInstanceOf(DuplicateResourceException.class);

        when(linkRepository.findByUserIdAndPlatformAndExternalId(USER_ID, ExternalPlatform.STEAM, "730"))
                .thenReturn(Optional.empty());
        when(linkRepository.findByUserIdAndGameIdAndPlatform(USER_ID, 20L, ExternalPlatform.STEAM))
                .thenReturn(Optional.of(link(target, ExternalPlatform.STEAM, 60)));
        assertThatThrownBy(() -> linker.linkTitle(USER_ID, 20L, title)).isInstanceOf(DuplicateResourceException.class);

        verify(linkRepository, never()).save(any(GamePlatformLink.class));
    }

    private void stubGames(Game... games) {
        when(gameRepository.findByIdAndUserId(any(), any())).thenReturn(Optional.empty());
        for (Game game : games) {
            when(gameRepository.findByIdAndUserId(game.getId(), USER_ID)).thenReturn(Optional.of(game));
        }
    }

    private static Game game(long id, ReviewStatus status) {
        return Game.builder().id(id).userId(USER_ID).name("Game " + id).reviewStatus(status).build();
    }

    private static GamePlatformLink link(Game game, ExternalPlatform platform, long minutes) {
        return GamePlatformLink.builder().userId(USER_ID).game(game).platform(platform).externalId(platform + "-1")
                .lastSyncedPlaytimeMinutes(minutes).lastSyncedAt(LocalDateTime.now()).experienceId(5L).build();
    }
}
