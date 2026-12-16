package com.estebanmm13.pytra_api.diary.service;

import com.estebanmm13.pytra_api.diary.dto.DiaryDayRequestDto;
import com.estebanmm13.pytra_api.diary.dto.DiaryDayResponseDto;
import com.estebanmm13.pytra_api.diary.dto.DiaryGameRequestDto;
import com.estebanmm13.pytra_api.diary.model.DiaryEntry;
import com.estebanmm13.pytra_api.diary.model.DiaryEntryGame;
import com.estebanmm13.pytra_api.diary.repository.DiaryEntryGameRepository;
import com.estebanmm13.pytra_api.diary.repository.DiaryEntryRepository;
import com.estebanmm13.pytra_api.error.InvalidRequestException;
import com.estebanmm13.pytra_api.error.ResourceNotFoundException;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.experiences.service.experienceService.ExperienceService;
import com.estebanmm13.pytra_api.experiences.service.onlinePlaytimeService.OnlinePlaytimeService;
import com.estebanmm13.pytra_api.diary.dto.DiaryLinkedGameDto;
import com.estebanmm13.pytra_api.games.model.ExternalPlatform;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.GamePlatformLink;
import com.estebanmm13.pytra_api.games.model.GameCategory;
import com.estebanmm13.pytra_api.games.repository.GamePlatformLinkRepository;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.platforms.model.Platform;
import com.estebanmm13.pytra_api.platforms.repository.PlatformRepository;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.platformsync.SyncedDlcRunFinder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class DiaryServiceImplTest {

    private static final Long USER_ID = 7L;
    private static final Long GAME_ID = 3L;
    private static final Long DLC_ID = 4L;
    private static final Long RUN_A = 11L;
    private static final Long RUN_B = 12L;
    private static final LocalDate DAY = LocalDate.of(2026, 10, 20);

    private final DiaryEntryRepository diaryEntryRepository = mock(DiaryEntryRepository.class);
    private final DiaryEntryGameRepository diaryEntryGameRepository = mock(DiaryEntryGameRepository.class);
    private final GameRepository gameRepository = mock(GameRepository.class);
    private final ExperienceRepository experienceRepository = mock(ExperienceRepository.class);
    private final GamePlatformLinkRepository gamePlatformLinkRepository = mock(GamePlatformLinkRepository.class);
    private final ExperienceService experienceService = mock(ExperienceService.class);
    private final OnlinePlaytimeService onlinePlaytimeService = mock(OnlinePlaytimeService.class);
    private final PlatformRepository platformRepository = mock(PlatformRepository.class);
    private final DiaryServiceImpl service = new DiaryServiceImpl(diaryEntryRepository, diaryEntryGameRepository,
            gameRepository, experienceRepository, gamePlatformLinkRepository, experienceService, onlinePlaytimeService,
            platformRepository, new SyncedDlcRunFinder(experienceRepository, gameRepository));

    @BeforeEach
    void setUp() {
        when(diaryEntryRepository.findByUserIdAndEntryDate(USER_ID, DAY)).thenReturn(Optional.empty());
        when(diaryEntryRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(gamePlatformLinkRepository.findGameIdsByUserIdAndPlatformIn(eq(USER_ID), any())).thenReturn(Set.of());
        when(gamePlatformLinkRepository.findAllByUserIdAndPlatformInWithGame(eq(USER_ID), any())).thenReturn(List.of());
        List<Platform> catalog = List.of(catalogPlatform(PC, "PC"), catalogPlatform(PS5, "PS5"), catalogPlatform(PS4, "PS4"));
        when(platformRepository.findAll()).thenReturn(catalog);
        catalog.forEach(p -> when(platformRepository.findById(p.getId())).thenReturn(Optional.of(p)));
    }

    @Test
    void newDayAddsTheHoursToTheOnlyRunInProgress() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO), run(RUN_B, ExperienceStatus.COMPLETADO));

        DiaryDayResponseDto day = service.saveDay(DAY, day(game(null, "2.5")), USER_ID).orElseThrow();

        verify(experienceService).addHours(RUN_A, new BigDecimal("2.5"), USER_ID);
        assertThat(day.totalHours()).isEqualByComparingTo("2.5");
        assertThat(day.games()).singleElement().satisfies(game -> {
            assertThat(game.experienceId()).isEqualTo(RUN_A);
            assertThat(game.countsHours()).isTrue();
        });
    }

    @Test
    void postgameRunCountsAsTheRunInProgress() {
        ownedGame(GameCategory.SINGLEPLAYER);
        Experience postgame = run(RUN_A, ExperienceStatus.COMPLETADO);
        postgame.setPostgame(true);
        runs(postgame, run(RUN_B, ExperienceStatus.COMPLETADO));

        service.saveDay(DAY, day(game(null, "2.5")), USER_ID);

        verify(experienceService).addHours(RUN_A, new BigDecimal("2.5"), USER_ID);
    }

    @Test
    void editingTheSameRunAppliesOnlyTheDifference() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));
        existingDay(line(RUN_A, "2.5", true));

        service.saveDay(DAY, day(game(null, "4")), USER_ID);

        verify(experienceService).addHours(RUN_A, new BigDecimal("1.5"), USER_ID);
    }

    @Test
    void unchangedHoursMoveNothing() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));
        existingDay(line(RUN_A, "2.50", true));

        service.saveDay(DAY, day(game(null, "2.5")), USER_ID);

        verifyNoInteractions(experienceService);
    }

    @Test
    void changingTheRunMovesTheHours() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO), run(RUN_B, ExperienceStatus.EN_CURSO));
        DiaryEntry entry = existingDay(line(RUN_A, "2", true));

        service.saveDay(DAY, day(game(RUN_B, "3")), USER_ID);

        verify(experienceService).addHours(RUN_A, new BigDecimal("-2"), USER_ID);
        verify(experienceService).addHours(RUN_B, new BigDecimal("3"), USER_ID);
        assertThat(entry.getGames()).singleElement().satisfies(line -> {
            assertThat(line.getExperienceId()).isEqualTo(RUN_B);
            assertThat(line.getHours()).isEqualByComparingTo("3");
        });
    }

    @Test
    void resavingWithoutARunKeepsTheLinesRunEvenWhenSeveralAreInProgress() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO), run(RUN_B, ExperienceStatus.EN_CURSO));
        existingDay(line(RUN_B, "1", true));

        service.saveDay(DAY, day(game(null, "1.25")), USER_ID);

        verify(experienceService).addHours(RUN_B, new BigDecimal("0.25"), USER_ID);
    }

    @Test
    void removingAGameFromTheDaySubtractsItsHours() {
        ownedGame(GameCategory.SINGLEPLAYER);
        DiaryEntry entry = existingDay(line(RUN_A, "2", true));
        DiaryDayRequestDto noteOnly = day();
        noteOnly.setNote("Rest day");

        service.saveDay(DAY, noteOnly, USER_ID);

        verify(experienceService).addHours(RUN_A, new BigDecimal("-2"), USER_ID);
        assertThat(entry.getGames()).isEmpty();
        assertThat(entry.getNote()).isEqualTo("Rest day");
    }

    @Test
    void deletingTheDaySubtractsEveryCountedLine() {
        DiaryEntry entry = existingDay(line(RUN_A, "2", true));

        service.deleteDay(DAY, USER_ID);

        verify(experienceService).addHours(RUN_A, new BigDecimal("-2"), USER_ID);
        verify(diaryEntryRepository).delete(entry);
    }

    @Test
    void anEmptyDayIsDeleted() {
        DiaryEntry entry = existingDay(line(RUN_A, "2", true));

        Optional<DiaryDayResponseDto> result = service.saveDay(DAY, day(), USER_ID);

        assertThat(result).isEmpty();
        verify(experienceService).addHours(RUN_A, new BigDecimal("-2"), USER_ID);
        verify(diaryEntryRepository).delete(entry);
    }

    @Test
    void deletingAMissingDayIsNotFound() {
        assertThatThrownBy(() -> service.deleteDay(DAY, USER_ID)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void onlineGamesAddToTheOnlinePlaytime() {
        ownedGame(GameCategory.ONLINE);

        DiaryDayResponseDto day = service.saveDay(DAY, day(game(null, "1.75")), USER_ID).orElseThrow();

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("1.75"), USER_ID);
        verifyNoInteractions(experienceService);
        assertThat(day.games().get(0).countsHours()).isTrue();
        assertThat(day.games().get(0).experienceId()).isNull();
    }

    @Test
    void editingAnOnlineGameAppliesTheDifferenceToTheOnlinePlaytime() {
        ownedGame(GameCategory.ONLINE);
        existingDay(line(null, "3", true));

        service.saveDay(DAY, day(game(null, "1")), USER_ID);

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("-2"), USER_ID);
    }

    @Test
    void syncedGamesAreRecordedWithoutAddingHours() {
        ownedGame(GameCategory.SINGLEPLAYER);
        linked(ExternalPlatform.STEAM);

        DiaryDayResponseDto day = service.saveDay(DAY, day(game(null, "2")), USER_ID).orElseThrow();

        verifyNoInteractions(experienceService, onlinePlaytimeService);
        assertThat(day.games().get(0).countsHours()).isFalse();
        assertThat(day.games().get(0).synced()).isTrue();
    }

    @Test
    void aGameSyncedAfterItsLineWasCountedKeepsTheCountedHours() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));
        DiaryEntry entry = existingDay(line(RUN_A, "2", true));
        linked(ExternalPlatform.STEAM);

        service.saveDay(DAY, day(game(null, "2")), USER_ID);

        verifyNoInteractions(experienceService);
        assertThat(entry.getGames()).singleElement().satisfies(line -> assertThat(line.isCountsHours()).isTrue());
    }

    @Test
    void editingALineCountedBeforeTheGameWasSyncedAppliesTheDifference() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));
        existingDay(line(RUN_A, "2", true));
        linked(ExternalPlatform.STEAM);

        service.saveDay(DAY, day(game(null, "3")), USER_ID);

        verify(experienceService).addHours(RUN_A, new BigDecimal("1"), USER_ID);
    }

    @Test
    void aLineNotCountedForASyncedGameStaysUncounted() {
        ownedGame(GameCategory.SINGLEPLAYER);
        DiaryEntry entry = existingDay(line(RUN_A, "2", false));
        linked(ExternalPlatform.STEAM);
        when(experienceRepository.findByIdAndUserId(RUN_A, USER_ID)).thenReturn(Optional.of(run(RUN_A, ExperienceStatus.EN_CURSO)));
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));

        service.saveDay(DAY, day(game(RUN_A, "4")), USER_ID);

        verifyNoInteractions(experienceService, onlinePlaytimeService);
        assertThat(entry.getGames()).singleElement().satisfies(line -> assertThat(line.isCountsHours()).isFalse());
    }

    @Test
    void severalRunsInProgressRequireTheRunAndChangeNothing() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO), run(RUN_B, ExperienceStatus.EN_CURSO));

        assertThatThrownBy(() -> service.saveDay(DAY, day(game(null, "2")), USER_ID))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessage(InvalidRequestException.DIARY_RUN_REQUIRED)
                .satisfies(e -> assertThat(((InvalidRequestException) e).getFieldErrors())
                        .containsEntry("games[0].experienceId", InvalidRequestException.DIARY_RUN_REQUIRED));
        verifyNoInteractions(experienceService);
        verify(diaryEntryRepository, never()).save(any());
    }

    @Test
    void aGameWithoutRunsRequiresTheRun() {
        ownedGame(GameCategory.HYBRID);
        runs();

        assertThatThrownBy(() -> service.saveDay(DAY, day(game(null, "2")), USER_ID))
                .hasMessage(InvalidRequestException.DIARY_RUN_REQUIRED);
    }

    @Test
    void aRunOfAnotherGameIsRejected() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));

        assertThatThrownBy(() -> service.saveDay(DAY, day(game(99L, "2")), USER_ID))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessage(InvalidRequestException.INVALID_DIARY_RUN);
        verifyNoInteractions(experienceService);
    }

    @Test
    void aDetachedLineAddsItsHoursAgainWithoutSubtracting() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_B, ExperienceStatus.EN_CURSO));
        existingDay(line(null, "2", false));

        service.saveDay(DAY, day(game(null, "2")), USER_ID);

        verify(experienceService).addHours(RUN_B, new BigDecimal("2"), USER_ID);
        verify(experienceService, never()).addHours(eq(RUN_A), any(), anyLong());
        verifyNoInteractions(onlinePlaytimeService);
    }

    @Test
    void aForeignGameIsNotFound() {
        when(gameRepository.findByIdAndUserId(GAME_ID, USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.saveDay(DAY, day(game(null, "1")), USER_ID))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void theSameGameTwiceIsRejected() {
        assertThatThrownBy(() -> service.saveDay(DAY, day(game(null, "1"), game(null, "2")), USER_ID))
                .hasMessage(InvalidRequestException.DUPLICATE_DIARY_GAME);
    }

    @Test
    void datesOutsideTheRunBoundsAreRejected() {
        assertThatThrownBy(() -> service.saveDay(LocalDate.of(1969, 12, 31), day(game(null, "1")), USER_ID))
                .hasMessage(InvalidRequestException.INVALID_DIARY_DATE);
        assertThatThrownBy(() -> service.saveDay(LocalDate.now().plusDays(2), day(game(null, "1")), USER_ID))
                .hasMessage(InvalidRequestException.INVALID_DIARY_DATE);
    }

    @Test
    void rangesMustBeOrderedAndBounded() {
        assertThatThrownBy(() -> service.findRange(DAY, DAY.minusDays(1), USER_ID))
                .hasMessage(InvalidRequestException.INVALID_DIARY_RANGE);
        assertThatThrownBy(() -> service.findRange(DAY, DAY.plusDays(DiaryServiceImpl.MAX_RANGE_DAYS), USER_ID))
                .hasMessage(InvalidRequestException.INVALID_DIARY_RANGE);
    }

    @Test
    void rangeLeavesOutDaysLeftEmpty() {
        DiaryEntry empty = DiaryEntry.builder().userId(USER_ID).entryDate(DAY).build();
        DiaryEntry withNote = DiaryEntry.builder().userId(USER_ID).entryDate(DAY.plusDays(1)).note("Hi").build();
        when(diaryEntryRepository.findAllByUserIdAndEntryDateBetweenOrderByEntryDateAsc(USER_ID, DAY, DAY.plusDays(30)))
                .thenReturn(List.of(empty, withNote));

        List<DiaryDayResponseDto> days = service.findRange(DAY, DAY.plusDays(30), USER_ID);

        assertThat(days).extracting(DiaryDayResponseDto::date).containsExactly(DAY.plusDays(1));
    }

    @Test
    void resavingAnUnchangedAutoLineKeepsItAutoAndMovesNothing() {
        // Not synced any more and with one run in progress: a user line would count, an auto line never does.
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));
        DiaryEntry entry = existingDay(autoLine(RUN_A, "1.50"));

        DiaryDayResponseDto day = service.saveDay(DAY, day(game(null, "1.5")), USER_ID).orElseThrow();

        verifyNoInteractions(experienceService, onlinePlaytimeService);
        assertThat(entry.getGames()).singleElement().satisfies(line -> {
            assertThat(line.isAutoSynced()).isTrue();
            assertThat(line.isCountsHours()).isFalse();
            assertThat(line.getExperienceId()).isEqualTo(RUN_A);
        });
        assertThat(day.games()).singleElement().satisfies(game -> assertThat(game.autoSynced()).isTrue());
    }

    @Test
    void webEchoOfAnAutoLineKeepsItAuto() {
        // pytra-web reads hours as a JS number (1.50 -> 1.5, 0.33 -> 0.33), shows them rounded to 2 decimals,
        // and sends them back as numbers with the line's experienceId when it has one.
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO), run(RUN_B, ExperienceStatus.EN_CURSO));
        when(experienceRepository.findByIdAndUserId(RUN_A, USER_ID))
                .thenReturn(Optional.of(run(RUN_A, ExperienceStatus.EN_CURSO)));
        DiaryEntry entry = existingDay(autoLine(RUN_A, "1.50"));
        DiaryDayRequestDto webPayload = day(game(RUN_A, "1.5"));
        webPayload.setNote("Late session");

        service.saveDay(DAY, webPayload, USER_ID);

        verifyNoInteractions(experienceService, onlinePlaytimeService);
        assertThat(entry.getGames()).singleElement().satisfies(line -> {
            assertThat(line.isAutoSynced()).isTrue();
            assertThat(line.getExperienceId()).isEqualTo(RUN_A);
        });
    }

    @Test
    void editingAnAutoLineMovesTheDifferenceWhereTheSyncPutItsHoursAndKeepsItAuto() {
        // The sync added 1h to the online playtime; the user says it was 3h: 2h more, and the line keeps
        // dating them (auto, so the stats count it and later syncs of the day still merge into it).
        ownedGame(GameCategory.ONLINE);
        DiaryEntry entry = existingDay(autoLine(null, "1"));

        service.saveDay(DAY, day(game(null, "3")), USER_ID);

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("2"), USER_ID);
        verifyNoMoreInteractions(onlinePlaytimeService);
        verifyNoInteractions(experienceService);
        assertThat(entry.getGames()).singleElement().satisfies(line -> {
            assertThat(line.isAutoSynced()).isTrue();
            assertThat(line.isCountsHours()).isFalse();
            assertThat(line.getHours()).isEqualByComparingTo("3");
        });
    }

    @Test
    void loweringTheHoursOfAnAutoLineOfARunTakesThemOutOfThatRun() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));
        when(experienceRepository.findByIdAndUserId(RUN_A, USER_ID))
                .thenReturn(Optional.of(run(RUN_A, ExperienceStatus.EN_CURSO)));
        existingDay(autoLine(RUN_A, "1.50"));

        service.saveDay(DAY, day(game(RUN_A, "1")), USER_ID);

        verify(experienceService).addHours(RUN_A, new BigDecimal("-0.50"), USER_ID);
        verifyNoMoreInteractions(experienceService);
        verifyNoInteractions(onlinePlaytimeService);
    }

    @Test
    void movingAnAutoLineToAnotherRunMovesItsHoursWithIt() {
        ownedGame(GameCategory.SINGLEPLAYER);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO), run(RUN_B, ExperienceStatus.EN_CURSO));
        when(experienceRepository.findByIdAndUserId(RUN_B, USER_ID))
                .thenReturn(Optional.of(run(RUN_B, ExperienceStatus.EN_CURSO)));
        DiaryEntry entry = existingDay(autoLine(RUN_A, "1.50"));

        service.saveDay(DAY, day(game(RUN_B, "1.5")), USER_ID);

        verify(experienceService).addHours(RUN_A, new BigDecimal("-1.50"), USER_ID);
        verify(experienceService).addHours(RUN_B, new BigDecimal("1.5"), USER_ID);
        assertThat(entry.getGames()).singleElement().satisfies(line -> {
            assertThat(line.isAutoSynced()).isTrue();
            assertThat(line.getExperienceId()).isEqualTo(RUN_B);
        });
    }

    @Test
    void removingAnAutoLineSubtractsItsHoursFromWhereTheSyncPutThem() {
        ownedGame(GameCategory.ONLINE);
        existingDay(autoLine(null, "2"));
        DiaryDayRequestDto noteOnly = day();
        noteOnly.setNote("Rest day");

        service.saveDay(DAY, noteOnly, USER_ID);

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("-2"), USER_ID);
        verifyNoInteractions(experienceService);
    }

    // ---------------------------------------------------------------- online platform of a line

    private static final Long PC = 1L;
    private static final Long PS5 = 2L;
    private static final Long PS4 = 3L;

    @Test
    void anOnlineLineWithSeveralPlatformsAddsItsHoursToThePickedPlatform() {
        ownedGame(GameCategory.ONLINE);
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC, PS5));
        DiaryGameRequestDto game = game(null, "1.75");
        game.setPlatformId(PS5);

        DiaryDayResponseDto day = service.saveDay(DAY, day(game), USER_ID).orElseThrow();

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("1.75"), PS5, USER_ID);
        assertThat(day.games().get(0).platformId()).isEqualTo(PS5);
        assertThat(day.games().get(0).countsHours()).isTrue();
    }

    @Test
    void anOnlineLineGoesToTheOnlyOnlinePlatformWithoutAsking() {
        ownedGame(GameCategory.ONLINE);
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC));

        DiaryDayResponseDto day = service.saveDay(DAY, day(game(null, "2")), USER_ID).orElseThrow();

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("2"), PC, USER_ID);
        assertThat(day.games().get(0).platformId()).isEqualTo(PC);
    }

    @Test
    void anOnlineLineWithAStalePlatformGoesToTheOnlyOnlinePlatform() {
        ownedGame(GameCategory.ONLINE);
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC));
        DiaryGameRequestDto game = game(null, "2");
        game.setPlatformId(PS5);

        DiaryDayResponseDto day = service.saveDay(DAY, day(game), USER_ID).orElseThrow();

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("2"), PC, USER_ID);
        verify(onlinePlaytimeService, never()).addHours(GAME_ID, new BigDecimal("2"), PS5, USER_ID);
        assertThat(day.games().get(0).platformId()).isEqualTo(PC);
    }

    @Test
    void anOnlineLineWithSeveralPlatformsAndNoPlatformIsRefused() {
        ownedGame(GameCategory.ONLINE);
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC, PS5));

        assertThatThrownBy(() -> service.saveDay(DAY, day(game(null, "1")), USER_ID))
                .isInstanceOfSatisfying(InvalidRequestException.class, e -> {
                    assertThat(e.getMessage()).isEqualTo(InvalidRequestException.DIARY_PLATFORM_REQUIRED);
                    assertThat(e.getFieldErrors()).containsEntry("games[0].platformId",
                            InvalidRequestException.DIARY_PLATFORM_REQUIRED);
                });
        verifyNoInteractions(experienceService);
        verify(onlinePlaytimeService, never()).addHours(anyLong(), any(), any(), anyLong());
        verify(onlinePlaytimeService, never()).addHours(anyLong(), any(), anyLong());
        verify(diaryEntryRepository, never()).save(any());
    }

    @Test
    void anOnlineLineOnAPlatformNotPlayedOnlineIsRefused() {
        ownedGame(GameCategory.ONLINE);
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC, PS5));
        DiaryGameRequestDto game = game(null, "1");
        game.setPlatformId(99L);

        assertThatThrownBy(() -> service.saveDay(DAY, day(game), USER_ID))
                .isInstanceOfSatisfying(InvalidRequestException.class, e -> {
                    assertThat(e.getMessage()).isEqualTo(InvalidRequestException.INVALID_PLATFORM);
                    assertThat(e.getFieldErrors()).containsEntry("games[0].platformId",
                            InvalidRequestException.INVALID_PLATFORM);
                });
        verify(diaryEntryRepository, never()).save(any());
    }

    @Test
    void changingTheOnlinePlatformMovesTheHours() {
        ownedGame(GameCategory.ONLINE);
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC, PS5));
        DiaryEntryGame old = line(null, "3", true);
        old.setPlatformId(PC);
        existingDay(old);
        DiaryGameRequestDto game = game(null, "3");
        game.setPlatformId(PS5);

        service.saveDay(DAY, day(game), USER_ID);

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("-3"), PC, USER_ID);
        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("3"), PS5, USER_ID);
    }

    @Test
    void anEditedOnlineLineKeepsItsPlatformWhenNoneIsSent() {
        ownedGame(GameCategory.ONLINE);
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC, PS5));
        DiaryEntryGame old = line(null, "3", true);
        old.setPlatformId(PC);
        existingDay(old);

        service.saveDay(DAY, day(game(null, "1")), USER_ID);

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("-2"), PC, USER_ID);
    }

    @Test
    void deletingTheDayTakesTheHoursBackFromTheLinePlatform() {
        DiaryEntryGame old = line(null, "3", true);
        old.setPlatformId(PC);
        existingDay(old);

        service.deleteDay(DAY, USER_ID);

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("-3"), PC, USER_ID);
    }

    @Test
    void aHybridLineSentToOnlineAddsItsHoursToThePickedOnlinePlatform() {
        ownedGame(GameCategory.HYBRID);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC, PS5));
        DiaryGameRequestDto game = game(null, "2");
        game.setOnline(true);
        game.setPlatformId(PS5);

        DiaryDayResponseDto day = service.saveDay(DAY, day(game), USER_ID).orElseThrow();

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("2"), PS5, USER_ID);
        verifyNoInteractions(experienceService);
        assertThat(day.games()).singleElement().satisfies(line -> {
            assertThat(line.experienceId()).isNull();
            assertThat(line.platformId()).isEqualTo(PS5);
            assertThat(line.countsHours()).isTrue();
        });
    }

    @Test
    void aHybridLineSentToOnlineWithSeveralPlatformsAndNoPlatformIsRefused() {
        ownedGame(GameCategory.HYBRID);
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC, PS5));
        DiaryGameRequestDto game = game(null, "1");
        game.setOnline(true);

        assertThatThrownBy(() -> service.saveDay(DAY, day(game), USER_ID))
                .isInstanceOfSatisfying(InvalidRequestException.class, e -> assertThat(e.getFieldErrors())
                        .containsEntry("games[0].platformId", InvalidRequestException.DIARY_PLATFORM_REQUIRED));
        verify(diaryEntryRepository, never()).save(any());
    }

    @Test
    void aHybridLineWithoutOnlineStillGoesToTheRun() {
        ownedGame(GameCategory.HYBRID);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));

        service.saveDay(DAY, day(game(null, "2")), USER_ID);

        verify(experienceService).addHours(RUN_A, new BigDecimal("2"), USER_ID);
        verify(onlinePlaytimeService, never()).addHours(anyLong(), any(), anyLong());
        verify(onlinePlaytimeService, never()).addHours(anyLong(), any(), any(), anyLong());
    }

    @Test
    void movingAHybridLineFromOnlineToTheCampaignMovesTheHours() {
        ownedGame(GameCategory.HYBRID);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC, PS5));
        DiaryEntryGame old = line(null, "3", true);
        old.setPlatformId(PC);
        existingDay(old);
        DiaryGameRequestDto game = game(RUN_A, "3");
        game.setOnline(false);

        service.saveDay(DAY, day(game), USER_ID);

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("-3"), PC, USER_ID);
        verify(experienceService).addHours(RUN_A, new BigDecimal("3"), USER_ID);
    }

    @Test
    void aHybridOnlineLineStaysOnlineWhenOnlineIsNotSent() {
        ownedGame(GameCategory.HYBRID);
        runs(run(RUN_A, ExperienceStatus.EN_CURSO));
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC, PS5));
        DiaryEntryGame old = line(null, "3", true);
        old.setPlatformId(PC);
        existingDay(old);

        service.saveDay(DAY, day(game(null, "1")), USER_ID);

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("-2"), PC, USER_ID);
        verifyNoInteractions(experienceService);
    }

    @Test
    void aPsnLinkedGamePlayedOnlineOnPcAddsTheHours() {
        ownedGame(GameCategory.HYBRID);
        linked(ExternalPlatform.PSN_PS5);
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC, PS5));
        DiaryGameRequestDto game = game(null, "2");
        game.setOnline(true);
        game.setPlatformId(PC);

        DiaryDayResponseDto day = service.saveDay(DAY, day(game), USER_ID).orElseThrow();

        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("2"), PC, USER_ID);
        assertThat(day.games().get(0).countsHours()).isTrue();
        assertThat(day.games().get(0).platformId()).isEqualTo(PC);
        assertThat(day.games().get(0).synced()).isTrue();
    }

    @Test
    void aPsnLinkedGamePlayedOnlineOnPs5IsOnlyRecorded() {
        ownedGame(GameCategory.HYBRID);
        linked(ExternalPlatform.PSN_PS4);
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC, PS5));
        DiaryGameRequestDto game = game(null, "2");
        game.setOnline(true);
        game.setPlatformId(PS5);

        DiaryDayResponseDto day = service.saveDay(DAY, day(game), USER_ID).orElseThrow();

        verifyNoInteractions(experienceService);
        verify(onlinePlaytimeService, never()).addHours(anyLong(), any(), any(), anyLong());
        assertThat(day.games().get(0).countsHours()).isFalse();
    }

    @Test
    void aSteamLinkedGameOnPcIsOnlyRecordedUnlessPlayedOutsideSteam() {
        ownedGame(GameCategory.ONLINE);
        linked(ExternalPlatform.STEAM);
        when(onlinePlaytimeService.platformIdsOf(GAME_ID, USER_ID)).thenReturn(Set.of(PC));

        service.saveDay(DAY, day(game(null, "2")), USER_ID);
        verify(onlinePlaytimeService, never()).addHours(anyLong(), any(), any(), anyLong());

        DiaryGameRequestDto outside = game(null, "2");
        outside.setOutsideSync(true);
        DiaryDayResponseDto day = service.saveDay(DAY, day(outside), USER_ID).orElseThrow();
        verify(onlinePlaytimeService).addHours(GAME_ID, new BigDecimal("2"), PC, USER_ID);
        assertThat(day.games().get(0).countsHours()).isTrue();
    }

    @Test
    void aPsnLinkedGameWithARunOnPcAddsTheHoursToTheRun() {
        ownedGame(GameCategory.SINGLEPLAYER);
        linked(ExternalPlatform.PSN_PS5);
        Experience pcRun = run(RUN_A, ExperienceStatus.EN_CURSO);
        pcRun.setPlatform(catalogPlatform(PC, "PC"));
        runs(pcRun);

        DiaryDayResponseDto day = service.saveDay(DAY, day(game(null, "2")), USER_ID).orElseThrow();

        verify(experienceService).addHours(RUN_A, new BigDecimal("2"), USER_ID);
        assertThat(day.games().get(0).countsHours()).isTrue();
    }

    @Test
    void aDlcLineIsOnlyRecordedWhileTheSyncCountsTheDlcHours() {
        Game dlc = syncedDlc();

        DiaryDayResponseDto day = service.saveDay(DAY, day(gameOf(DLC_ID, "2")), USER_ID).orElseThrow();

        assertThat(day.games()).singleElement().satisfies(line -> {
            assertThat(line.gameId()).isEqualTo(dlc.getId());
            assertThat(line.countsHours()).isFalse();
        });
        verifyNoInteractions(experienceService);
        assertThat(service.findLinkedGames(USER_ID)).extracting(DiaryLinkedGameDto::gameId)
                .containsExactly(GAME_ID, DLC_ID);
    }

    @Test
    void movingTheBaseGamesAutoLineToTheDlcStillMovesItsHours() {
        syncedDlc();
        existingDay(autoLine(RUN_A, "2"));

        service.saveDay(DAY, day(gameOf(DLC_ID, "2")), USER_ID);

        verify(experienceService).addHours(RUN_A, new BigDecimal("-2"), USER_ID);
        verify(experienceService).addHours(RUN_B, new BigDecimal("2"), USER_ID);
    }

    @Test
    void movingTheDlcsAutoLineToTheBaseGameMovesItsHours() {
        syncedDlc();
        DiaryEntryGame auto = autoLine(RUN_B, "2");
        auto.setGameId(DLC_ID);
        existingDay(auto);

        service.saveDay(DAY, day(game(RUN_A, "2")), USER_ID);

        verify(experienceService).addHours(RUN_B, new BigDecimal("-2"), USER_ID);
        verify(experienceService).addHours(RUN_A, new BigDecimal("2"), USER_ID);
    }

    @Test
    void linkedGamesTellTheSourcesAndTheCatalogPlatformsTheyCover() {
        linked(ExternalPlatform.PSN_PS5);

        assertThat(service.findLinkedGames(USER_ID)).containsExactly(
                new DiaryLinkedGameDto(GAME_ID, List.of("PSN"), List.of(
                        new DiaryLinkedGameDto.CoveredPlatform(PS5, "PSN"),
                        new DiaryLinkedGameDto.CoveredPlatform(PS4, "PSN"))));
    }

    private static DiaryEntryGame autoLine(Long experienceId, String hours) {
        DiaryEntryGame line = line(experienceId, hours, false);
        line.setAutoSynced(true);
        return line;
    }

    private Game ownedGame(GameCategory category) {
        Game game = new Game();
        game.setId(GAME_ID);
        game.setUserId(USER_ID);
        game.setName("Hades");
        game.setCategory(category);
        when(gameRepository.findByIdAndUserId(GAME_ID, USER_ID)).thenReturn(Optional.of(game));
        when(gameRepository.findAllById(any())).thenReturn(List.of(game));
        return game;
    }

    /** A finished base game linked to PS5 (RUN_A) whose DLC is being played there (RUN_B). */
    private Game syncedDlc() {
        Game base = ownedGame(GameCategory.SINGLEPLAYER);
        base.setReviewStatus(ReviewStatus.CONFIRMED);
        Game dlc = new Game();
        dlc.setId(DLC_ID);
        dlc.setUserId(USER_ID);
        dlc.setName("Hades DLC");
        dlc.setCategory(GameCategory.SINGLEPLAYER);
        dlc.setParentGame(base);
        when(gameRepository.findByIdAndUserId(DLC_ID, USER_ID)).thenReturn(Optional.of(dlc));
        when(gameRepository.findAllById(any())).thenReturn(List.of(base, dlc));
        when(gameRepository.findBaseGameIdsByUserId(USER_ID)).thenReturn(Set.of(GAME_ID));
        GamePlatformLink link = GamePlatformLink.builder().userId(USER_ID).game(base).platform(ExternalPlatform.PSN_PS5)
                .externalId("x").lastSyncedPlaytimeMinutes(0L).build();
        when(gamePlatformLinkRepository.findAllByUserIdAndPlatformInWithGame(eq(USER_ID), any())).thenReturn(List.of(link));
        Experience finished = run(RUN_A, ExperienceStatus.COMPLETADO);
        finished.setPlatform(catalogPlatform(PS5, "PS5"));
        runs(finished);
        Experience playing = run(RUN_B, ExperienceStatus.EN_CURSO);
        playing.setGameId(DLC_ID);
        playing.setPlatform(catalogPlatform(PS5, "PS5"));
        when(experienceRepository.findAllByGameIdAndUserId(DLC_ID, USER_ID)).thenReturn(List.of(playing));
        when(experienceRepository.findUnlinkedDlcRuns(USER_ID, GAME_ID, ExternalPlatform.PSN_PS5)).thenReturn(List.of(playing));
        return dlc;
    }

    private static DiaryGameRequestDto gameOf(Long gameId, String hours) {
        DiaryGameRequestDto game = game(null, hours);
        game.setGameId(gameId);
        return game;
    }

    private void linked(ExternalPlatform... platforms) {
        Game game = new Game();
        game.setId(GAME_ID);
        List<GamePlatformLink> links = java.util.Arrays.stream(platforms)
                .map(platform -> GamePlatformLink.builder().userId(USER_ID).game(game).platform(platform)
                        .externalId("x").lastSyncedPlaytimeMinutes(0L).build())
                .toList();
        when(gamePlatformLinkRepository.findGameIdsByUserIdAndPlatformIn(eq(USER_ID), any())).thenReturn(Set.of(GAME_ID));
        when(gamePlatformLinkRepository.findAllByUserIdAndPlatformInWithGame(eq(USER_ID), any())).thenReturn(links);
    }

    private static Platform catalogPlatform(Long id, String legacyCode) {
        return Platform.builder().id(id).name(legacyCode).legacyCode(legacyCode).build();
    }

    private void runs(Experience... runs) {
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(List.of(runs));
    }

    private static Experience run(Long id, ExperienceStatus status) {
        return Experience.builder().id(id).userId(USER_ID).gameId(GAME_ID).runLabel("Run " + id).status(status)
                .hours(0.0).build();
    }

    private DiaryEntry existingDay(DiaryEntryGame... lines) {
        DiaryEntry entry = DiaryEntry.builder().id(1L).userId(USER_ID).entryDate(DAY).games(new ArrayList<>()).build();
        for (DiaryEntryGame line : lines) {
            line.setEntry(entry);
            entry.getGames().add(line);
        }
        when(diaryEntryRepository.findByUserIdAndEntryDate(USER_ID, DAY)).thenReturn(Optional.of(entry));
        return entry;
    }

    private static DiaryEntryGame line(Long experienceId, String hours, boolean countsHours) {
        return DiaryEntryGame.builder().gameId(GAME_ID).experienceId(experienceId).hours(new BigDecimal(hours))
                .countsHours(countsHours).build();
    }

    private static DiaryGameRequestDto game(Long experienceId, String hours) {
        DiaryGameRequestDto game = new DiaryGameRequestDto();
        game.setGameId(GAME_ID);
        game.setExperienceId(experienceId);
        game.setHours(new BigDecimal(hours));
        return game;
    }

    private static DiaryDayRequestDto day(DiaryGameRequestDto... games) {
        DiaryDayRequestDto day = new DiaryDayRequestDto();
        day.setGames(new ArrayList<>(List.of(games)));
        return day;
    }
}
