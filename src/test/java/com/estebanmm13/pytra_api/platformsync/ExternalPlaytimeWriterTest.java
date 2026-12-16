package com.estebanmm13.pytra_api.platformsync;

import com.estebanmm13.pytra_api.config.AppTimeZone;
import com.estebanmm13.pytra_api.diary.service.SyncedPlayRecorder;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.experiences.model.OnlinePlaytime;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRepository;
import com.estebanmm13.pytra_api.experiences.service.hybridPlaytime.HybridPlaytimeReconciler;
import com.estebanmm13.pytra_api.games.model.ExternalPlatform;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.GameCategory;
import com.estebanmm13.pytra_api.games.model.GamePlatformLink;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GamePlatformLinkRepository;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.platforms.model.Platform;
import com.estebanmm13.pytra_api.platforms.service.PlatformService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalPlaytimeWriterTest {

    private static final long USER_ID = 1L;
    private static final long GAME_ID = 10L;

    private final ExperienceRepository experienceRepository = mock(ExperienceRepository.class);
    private final OnlinePlaytimeRepository onlinePlaytimeRepository = mock(OnlinePlaytimeRepository.class);
    private final PlatformService platformService = mock(PlatformService.class);
    private final GamePlatformLinkRepository gamePlatformLinkRepository = mock(GamePlatformLinkRepository.class);
    private final HybridPlaytimeReconciler hybridPlaytimeReconciler =
            new HybridPlaytimeReconciler(experienceRepository, onlinePlaytimeRepository, gamePlatformLinkRepository,
                    platformService);
    private final GameRepository gameRepository = mock(GameRepository.class);
    private final SyncedPlayRecorder syncedPlayRecorder = mock(SyncedPlayRecorder.class);
    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

    // App zone = server zone here, so the play day is now.toLocalDate() in the recording tests.
    private final ExternalPlaytimeWriter writer = new ExternalPlaytimeWriter(
            experienceRepository, onlinePlaytimeRepository, platformService, hybridPlaytimeReconciler, syncedPlayRecorder,
            AppTimeZone.of(ZoneId.systemDefault()), new SyncedDlcRunFinder(experienceRepository, gameRepository));

    @BeforeEach
    void setUp() {
        long id = 1;
        for (String code : List.of("PC", "PS4", "PS5")) {
            when(platformService.requireByLegacyCode(code))
                    .thenReturn(Platform.builder().id(id++).name(code).legacyCode(code).build());
        }
        when(experienceRepository.save(any(Experience.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void onlineSyncDeltaGoesToTheLinkPlatformAddingItWhenMissing() {
        Game game = game(GameCategory.ONLINE, ReviewStatus.CONFIRMED);
        GamePlatformLink steam = link(game, ExternalPlatform.STEAM, 600);
        OnlinePlaytime stored = OnlinePlaytime.builder().userId(USER_ID).gameId(GAME_ID).totalHours(20.0).build();
        when(onlinePlaytimeRepository.findByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(Optional.of(stored));

        writer.applySyncedTotal(steam, 720, LocalDateTime.of(2026, 10, 31, 10, 0));

        // Steam is PC: the 2 new hours are PC's, and PC becomes one of the online platforms.
        assertThat(stored.getTotalHours()).isEqualTo(22.0);
        assertThat(stored.getPlatforms()).extracting(Platform::getLegacyCode).containsExactly("PC");
        assertThat(stored.getPlatformHours()).containsExactlyEntriesOf(java.util.Map.of(1L, 2.0));
    }

    @Test
    void onlineConfirmGivesTheImportedHoursToEachLinkPlatform() {
        Game game = game(GameCategory.ONLINE, ReviewStatus.CONFIRMED);
        GamePlatformLink ps4 = link(game, ExternalPlatform.PSN_PS4, 60);
        GamePlatformLink ps5 = link(game, ExternalPlatform.PSN_PS5, 180);
        when(onlinePlaytimeRepository.findByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(Optional.empty());

        writer.importTotalsOnConfirm(List.of(ps4, ps5), game);

        ArgumentCaptor<OnlinePlaytime> saved = ArgumentCaptor.forClass(OnlinePlaytime.class);
        verify(onlinePlaytimeRepository).save(saved.capture());
        assertThat(saved.getValue().getTotalHours()).isEqualTo(4.0);
        assertThat(saved.getValue().getPlatformHours()).containsExactlyInAnyOrderEntriesOf(java.util.Map.of(2L, 1.0, 3L, 3.0));
    }

    @Test
    void singleplayerConfirmCreatesOneCanonicalRunPerLinkOnItsOwnPlatform() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);
        GamePlatformLink ps4 = link(game, ExternalPlatform.PSN_PS4, 120);
        GamePlatformLink ps5 = link(game, ExternalPlatform.PSN_PS5, 90);

        writer.importTotalsOnConfirm(List.of(ps4, ps5), game);

        ArgumentCaptor<Experience> runs = ArgumentCaptor.forClass(Experience.class);
        verify(experienceRepository, times(2)).save(runs.capture());
        assertThat(runs.getAllValues())
                .extracting(run -> run.getPlatform().getLegacyCode(), Experience::getHours, Experience::getRunLabel)
                .containsExactly(
                        tuple("PS4", 2.0, "Importado de PlayStation"),
                        tuple("PS5", 1.5, "Importado de PlayStation"));
    }

    @Test
    void steamCanonicalRunStaysOnPc() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);

        writer.importTotalsOnConfirm(List.of(link(game, ExternalPlatform.STEAM, 60)), game);

        ArgumentCaptor<Experience> run = ArgumentCaptor.forClass(Experience.class);
        verify(experienceRepository).save(run.capture());
        assertThat(run.getValue().getPlatform().getLegacyCode()).isEqualTo("PC");
        assertThat(run.getValue().getRunLabel()).isEqualTo("Importado de Steam");
    }

    @Test
    void onlineConfirmTakesMaxOfTypedHoursAndSumOfLinks() {
        Game game = game(GameCategory.ONLINE, ReviewStatus.CONFIRMED);
        OnlinePlaytime typed = OnlinePlaytime.builder().userId(USER_ID).gameId(GAME_ID).totalHours(2.0).build();
        when(onlinePlaytimeRepository.findByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(Optional.of(typed));

        writer.importTotalsOnConfirm(List.of(
                link(game, ExternalPlatform.PSN_PS4, 120), link(game, ExternalPlatform.PSN_PS5, 60)), game);

        assertThat(typed.getTotalHours()).isEqualTo(3.0);
        verify(onlinePlaytimeRepository).save(typed);
    }

    @Test
    void onlineSyncKeepsTheUserFlagsAndCreatesRowsWithoutThem() {
        Game game = game(GameCategory.ONLINE, ReviewStatus.CONFIRMED);
        OnlinePlaytime typed = OnlinePlaytime.builder().userId(USER_ID).gameId(GAME_ID).totalHours(2.0)
                .platinum(true).build();
        when(onlinePlaytimeRepository.findByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(Optional.of(typed));

        writer.importTotalsOnConfirm(List.of(link(game, ExternalPlatform.STEAM, 600)), game);

        assertThat(typed.getPlatinum()).isTrue();
        assertThat(typed.getFullCompletion()).isFalse();

        when(onlinePlaytimeRepository.findByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(Optional.empty());
        writer.importTotalsOnConfirm(List.of(link(game, ExternalPlatform.STEAM, 60)), game);

        ArgumentCaptor<OnlinePlaytime> created = ArgumentCaptor.forClass(OnlinePlaytime.class);
        verify(onlinePlaytimeRepository, times(2)).save(created.capture());
        OnlinePlaytime fresh = created.getValue();
        assertThat(fresh).isNotSameAs(typed);
        assertThat(fresh.getPlatinum()).isFalse();
        assertThat(fresh.getFullCompletion()).isFalse();
    }

    @Test
    void onlineConfirmKeepsLargerTypedHours() {
        Game game = game(GameCategory.HYBRID, ReviewStatus.CONFIRMED);
        OnlinePlaytime typed = OnlinePlaytime.builder().userId(USER_ID).gameId(GAME_ID).totalHours(50.0).build();
        when(onlinePlaytimeRepository.findByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(Optional.of(typed));

        writer.importTotalsOnConfirm(List.of(link(game, ExternalPlatform.STEAM, 600)), game);

        assertThat(typed.getTotalHours()).isEqualTo(50.0);
    }

    @Test
    void syncedTotalOnPendingGameOnlyMovesTheBaseline() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.PENDING_REVIEW);
        GamePlatformLink link = link(game, ExternalPlatform.PSN_PS5, 60);

        boolean updated = writer.applySyncedTotal(link, 120, LocalDateTime.now());

        assertThat(updated).isFalse();
        assertThat(link.getLastSyncedPlaytimeMinutes()).isEqualTo(120L);
        verify(experienceRepository, never()).save(any());
    }

    @Test
    void negativeDeltaLowersBaselineWithoutTouchingUserData() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);
        GamePlatformLink link = link(game, ExternalPlatform.PSN_PS4, 120);

        boolean updated = writer.applySyncedTotal(link, 60, LocalDateTime.now());

        assertThat(updated).isFalse();
        assertThat(link.getLastSyncedPlaytimeMinutes()).isEqualTo(60L);
        verify(experienceRepository, never()).save(any());
    }

    @Test
    void deltaGoesToTheDlcRunWhenTheBaseGameIsFinished() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);
        GamePlatformLink link = link(game, ExternalPlatform.PSN_PS5, 60);
        Experience finished = ps5Run(100L, GAME_ID, "Run 1", ExperienceStatus.COMPLETADO, 30.0);
        link.setExperienceId(100L);
        Experience dlc = ps5Run(200L, 20L, "Run 1", ExperienceStatus.EN_CURSO, 1.0);
        when(experienceRepository.findByIdAndUserId(100L, USER_ID)).thenReturn(Optional.of(finished));
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(List.of(finished));
        when(experienceRepository.findUnlinkedDlcRuns(USER_ID, GAME_ID, ExternalPlatform.PSN_PS5)).thenReturn(List.of(dlc));
        LocalDateTime now = LocalDateTime.of(2026, 12, 17, 22, 0);

        boolean updated = writer.applySyncedTotal(link, 180, now);

        assertThat(updated).isTrue();
        assertThat(dlc.getHours()).isEqualTo(3.0);
        assertThat(finished.getHours()).isEqualTo(30.0);
        assertThat(link.getExperienceId()).isEqualTo(100L);
        assertThat(link.getLastSyncedPlaytimeMinutes()).isEqualTo(180L);
        verify(experienceRepository).save(dlc);
        verify(syncedPlayRecorder).record(USER_ID, 20L, 200L, now.toLocalDate(), 120);
    }

    @Test
    void positiveDeltaOnConfirmedGameIsAddedToItsPlatformRun() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);
        GamePlatformLink link = link(game, ExternalPlatform.PSN_PS5, 60);

        boolean updated = writer.applySyncedTotal(link, 150, LocalDateTime.now());

        assertThat(updated).isTrue();
        ArgumentCaptor<Experience> run = ArgumentCaptor.forClass(Experience.class);
        verify(experienceRepository).save(run.capture());
        assertThat(run.getValue().getHours()).isEqualTo(1.5);
        assertThat(run.getValue().getPlatform().getLegacyCode()).isEqualTo("PS5");
    }

    @Test
    void hybridConfirmLeavesOutRunsAlreadyLoggedOnTheLinkedPlatform() {
        Game game = game(GameCategory.HYBRID, ReviewStatus.CONFIRMED);
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(List.of(run("PC", 40.0)));

        writer.importTotalsOnConfirm(List.of(link(game, ExternalPlatform.STEAM, 60 * 60)), game);

        ArgumentCaptor<OnlinePlaytime> online = ArgumentCaptor.forClass(OnlinePlaytime.class);
        verify(onlinePlaytimeRepository).save(online.capture());
        assertThat(online.getValue().getTotalHours()).isEqualTo(20.0);
    }

    @Test
    void onlineConfirmIgnoresRunsAndKeepsTheWholeSyncedTotal() {
        Game game = game(GameCategory.ONLINE, ReviewStatus.CONFIRMED);
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(List.of(run("PC", 40.0)));

        writer.importTotalsOnConfirm(List.of(link(game, ExternalPlatform.STEAM, 60 * 60)), game);

        ArgumentCaptor<OnlinePlaytime> online = ArgumentCaptor.forClass(OnlinePlaytime.class);
        verify(onlinePlaytimeRepository).save(online.capture());
        assertThat(online.getValue().getTotalHours()).isEqualTo(60.0);
    }

    @Test
    void hybridSyncDeltaIsAbsorbedByARunThatCoversIt() {
        Game game = game(GameCategory.HYBRID, ReviewStatus.CONFIRMED);
        GamePlatformLink link = link(game, ExternalPlatform.STEAM, 30 * 60);
        when(gamePlatformLinkRepository.findAllByUserIdAndGameId(USER_ID, GAME_ID)).thenReturn(List.of(link));
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(List.of(run("PC", 40.0)));

        boolean updated = writer.applySyncedTotal(link, 35 * 60, LocalDateTime.now());

        assertThat(updated).isFalse();
        assertThat(link.getLastSyncedPlaytimeMinutes()).isEqualTo(35L * 60);
        verify(onlinePlaytimeRepository, never()).save(any());
    }

    @Test
    void hybridSyncDeltaBeyondTheRunsGoesToOnlineHours() {
        Game game = game(GameCategory.HYBRID, ReviewStatus.CONFIRMED);
        GamePlatformLink link = link(game, ExternalPlatform.STEAM, 50 * 60);
        OnlinePlaytime online = OnlinePlaytime.builder().userId(USER_ID).gameId(GAME_ID).totalHours(15.0).build();
        when(onlinePlaytimeRepository.findByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(Optional.of(online));
        when(gamePlatformLinkRepository.findAllByUserIdAndGameId(USER_ID, GAME_ID)).thenReturn(List.of(link));
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(List.of(run("PC", 40.0)));

        // Share 50 - 40 = 10 -> 60 - 40 = 20: +10 on top of the 15 already there (5 typed by hand).
        boolean updated = writer.applySyncedTotal(link, 60 * 60, LocalDateTime.now());

        assertThat(updated).isTrue();
        assertThat(online.getTotalHours()).isEqualTo(25.0);
        verify(onlinePlaytimeRepository).save(online);
    }

    @Test
    void hybridNegativeDeltaStillNeverSubtracts() {
        Game game = game(GameCategory.HYBRID, ReviewStatus.CONFIRMED);
        GamePlatformLink link = link(game, ExternalPlatform.STEAM, 60 * 60);

        boolean updated = writer.applySyncedTotal(link, 30 * 60, LocalDateTime.now());

        assertThat(updated).isFalse();
        verify(onlinePlaytimeRepository, never()).save(any());
    }

    @Test
    void firstDeltaGoesToTheOnlyInProgressRunOnTheLinksPlatform() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);
        GamePlatformLink link = link(game, ExternalPlatform.PSN_PS5, 60);
        Experience manual = inProgressRun(7L, "PS5", 15.0);
        Experience finishedPs5 = run("PS5", 30.0);
        finishedPs5.setStatus(ExperienceStatus.COMPLETADO);
        Experience pcRun = inProgressRun(8L, "PC", 2.0);
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID))
                .thenReturn(List.of(manual, finishedPs5, pcRun));

        boolean updated = writer.applySyncedTotal(link, 60 + 78, LocalDateTime.now());

        assertThat(updated).isTrue();
        assertThat(link.getExperienceId()).isEqualTo(7L);
        assertThat(manual.getHours()).isCloseTo(16.3, within(1e-9));
        verify(experienceRepository).save(manual);
        verify(platformService, never()).requireByLegacyCode(any());
    }

    @Test
    void severalInProgressRunsOnThePlatformStillGetACanonicalRun() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);
        GamePlatformLink link = link(game, ExternalPlatform.PSN_PS5, 0);
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID))
                .thenReturn(List.of(inProgressRun(7L, "PS5", 15.0), inProgressRun(9L, "PS5", 3.0)));

        writer.applySyncedTotal(link, 60, LocalDateTime.now());

        ArgumentCaptor<Experience> created = ArgumentCaptor.forClass(Experience.class);
        verify(experienceRepository).save(created.capture());
        assertThat(created.getValue().getRunLabel()).isEqualTo("Importado de PlayStation");
        assertThat(created.getValue().getHours()).isEqualTo(1.0);
    }

    @Test
    void confirmAdoptsTheInProgressRunKeepingTheLargerHours() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);
        Experience manual = inProgressRun(7L, "PC", 3.0);
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(List.of(manual));
        GamePlatformLink steam = link(game, ExternalPlatform.STEAM, 300);

        writer.importTotalsOnConfirm(List.of(steam), game);

        assertThat(steam.getExperienceId()).isEqualTo(7L);
        assertThat(manual.getHours()).isEqualTo(5.0);
        verify(experienceRepository).save(manual);
        verify(platformService, never()).requireByLegacyCode(any());
    }

    // ---- Diary auto lines ----------------------------------------------------------------

    @Test
    void singleplayerDeltaIsRecordedInTheDiaryOnTheCanonicalRun() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);
        Experience manual = inProgressRun(7L, "PS5", 15.0);
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(List.of(manual));
        GamePlatformLink link = link(game, ExternalPlatform.PSN_PS5, 60);
        LocalDateTime now = LocalDateTime.of(2026, 10, 29, 20, 0);

        writer.applySyncedTotal(link, 150, now);

        verify(syncedPlayRecorder).record(USER_ID, GAME_ID, 7L, now.toLocalDate(), 90);
    }

    @Test
    void onlineAndHybridDeltasAreRecordedWithoutRun() {
        LocalDateTime now = LocalDateTime.of(2026, 10, 29, 20, 0);
        Game online = game(GameCategory.ONLINE, ReviewStatus.CONFIRMED);
        writer.applySyncedTotal(link(online, ExternalPlatform.STEAM, 600), 660, now);
        verify(syncedPlayRecorder).record(USER_ID, GAME_ID, null, now.toLocalDate(), 60);

    }

    @Test
    void aHybridDeltaRecordsOnlyTheOnlineHoursItAdded() {
        // The diary line dates online hours, so it holds what the online playtime got: a delta the PC runs
        // already hold (synced 30h -> 35h under 40h of runs) adds nothing and records nothing.
        LocalDateTime now = LocalDateTime.of(2026, 10, 29, 20, 0);
        Game hybrid = game(GameCategory.HYBRID, ReviewStatus.CONFIRMED);
        GamePlatformLink absorbed = link(hybrid, ExternalPlatform.STEAM, 30 * 60);
        when(gamePlatformLinkRepository.findAllByUserIdAndGameId(USER_ID, GAME_ID)).thenReturn(List.of(absorbed));
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(List.of(run("PC", 40.0)));
        writer.applySyncedTotal(absorbed, 35 * 60, now);
        verify(syncedPlayRecorder, never()).record(any(), any(), any(), any(), anyLong());

        // 30h -> 35h over 33h of runs: the online share goes 0h -> 2h, and only those 2h are recorded.
        GamePlatformLink partly = link(hybrid, ExternalPlatform.STEAM, 30 * 60);
        when(gamePlatformLinkRepository.findAllByUserIdAndGameId(USER_ID, GAME_ID)).thenReturn(List.of(partly));
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(List.of(run("PC", 33.0)));
        writer.applySyncedTotal(partly, 35 * 60, now);
        verify(syncedPlayRecorder).record(USER_ID, GAME_ID, null, now.toLocalDate(), 120);
    }

    @Test
    void pendingNegativeUnchangedAndUncategorisedDeltasAreNotRecorded() {
        LocalDateTime now = LocalDateTime.now();
        writer.applySyncedTotal(link(game(GameCategory.SINGLEPLAYER, ReviewStatus.PENDING_REVIEW),
                ExternalPlatform.STEAM, 60), 600, now);
        writer.applySyncedTotal(link(game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED),
                ExternalPlatform.STEAM, 600), 60, now);
        writer.applySyncedTotal(link(game(GameCategory.ONLINE, ReviewStatus.CONFIRMED),
                ExternalPlatform.STEAM, 600), 600, now);
        writer.applySyncedTotal(link(game(null, ReviewStatus.CONFIRMED), ExternalPlatform.STEAM, 60), 120, now);

        verify(syncedPlayRecorder, never()).record(any(), any(), any(), any(), anyLong());
    }

    @Test
    void confirmImportIsNeverRecordedInTheDiary() {
        Game game = game(GameCategory.ONLINE, ReviewStatus.CONFIRMED);

        writer.importTotalsOnConfirm(List.of(link(game, ExternalPlatform.STEAM, 600 * 60)), game);

        verify(syncedPlayRecorder, never()).record(any(), any(), any(), any(), anyLong());
    }

    @Test
    void playDateUsesLastPlayedOnlyWhenItFallsBetweenThePreviousSyncAndNow() {
        LocalDateTime previousSync = LocalDateTime.of(2026, 10, 27, 22, 0);
        LocalDateTime now = LocalDateTime.of(2026, 10, 29, 9, 0);
        Instant yesterday = LocalDateTime.of(2026, 10, 28, 20, 30).atZone(UTC).toInstant();
        Instant beforePreviousSync = LocalDateTime.of(2026, 10, 20, 12, 0).atZone(UTC).toInstant();
        Instant future = LocalDateTime.of(2026, 10, 30, 12, 0).atZone(UTC).toInstant();

        assertThat(ExternalPlaytimeWriter.playDate(yesterday, previousSync, now, UTC, UTC))
                .isEqualTo(LocalDate.of(2026, 10, 28));
        assertThat(ExternalPlaytimeWriter.playDate(null, previousSync, now, UTC, UTC)).isEqualTo(now.toLocalDate());
        assertThat(ExternalPlaytimeWriter.playDate(beforePreviousSync, previousSync, now, UTC, UTC))
                .isEqualTo(now.toLocalDate());
        assertThat(ExternalPlaytimeWriter.playDate(future, previousSync, now, UTC, UTC)).isEqualTo(now.toLocalDate());
        assertThat(ExternalPlaytimeWriter.playDate(yesterday, null, now, UTC, UTC))
                .isEqualTo(LocalDate.of(2026, 10, 28));
    }

    @Test
    void aSessionPastMidnightIsSplitBetweenBothDays() {
        // Madrid user plays 23:00 -> 01:30 (UTC server: 22:00 -> 00:30) and syncs the next morning.
        Game game = game(GameCategory.ONLINE, ReviewStatus.CONFIRMED);
        GamePlatformLink link = link(game, ExternalPlatform.STEAM, 600);
        link.setLastSyncedAt(LocalDateTime.of(2026, 10, 20, 12, 0).atZone(MADRID)
                .withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime());
        link.setLastPlayedAt(LocalDateTime.of(2026, 10, 22, 1, 30).atZone(MADRID).toInstant());
        LocalDateTime now = LocalDateTime.of(2026, 10, 22, 10, 0).atZone(MADRID)
                .withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        ExternalPlaytimeWriter madridWriter = new ExternalPlaytimeWriter(experienceRepository,
                onlinePlaytimeRepository, platformService, hybridPlaytimeReconciler, syncedPlayRecorder,
                AppTimeZone.of(MADRID), new SyncedDlcRunFinder(experienceRepository, gameRepository));

        madridWriter.applySyncedTotal(link, 750, now);

        verify(syncedPlayRecorder).record(USER_ID, GAME_ID, null, LocalDate.of(2026, 10, 21), 60);
        verify(syncedPlayRecorder).record(USER_ID, GAME_ID, null, LocalDate.of(2026, 10, 22), 90);
    }

    @Test
    void playDaysSpreadTheDeltaBackFromTheLastPlayedTime() {
        LocalDateTime previousSync = LocalDateTime.of(2026, 10, 20, 12, 0);
        LocalDateTime now = LocalDateTime.of(2026, 10, 22, 10, 0);
        Instant end = LocalDateTime.of(2026, 10, 22, 1, 30).atZone(UTC).toInstant();

        // Same day: one entry.
        assertThat(ExternalPlaytimeWriter.playDays(end, previousSync, now, 60, UTC, UTC))
                .containsExactly(java.util.Map.entry(LocalDate.of(2026, 10, 22), 60L));
        // Over two midnights: 26h ending 01:30 -> 30 min, 24h, 90 min.
        assertThat(ExternalPlaytimeWriter.playDays(end, previousSync, now, 26 * 60, UTC, UTC))
                .containsExactly(
                        java.util.Map.entry(LocalDate.of(2026, 10, 20), 30L),
                        java.util.Map.entry(LocalDate.of(2026, 10, 21), 24 * 60L),
                        java.util.Map.entry(LocalDate.of(2026, 10, 22), 90L));
        // The play cannot start before the previous sync: 00:00 -> 01:30 holds all 150 minutes.
        LocalDateTime midnightSync = LocalDateTime.of(2026, 10, 22, 0, 0);
        assertThat(ExternalPlaytimeWriter.playDays(end, midnightSync, now, 150, UTC, UTC))
                .containsExactly(java.util.Map.entry(LocalDate.of(2026, 10, 22), 150L));
    }

    @Test
    void playDateIsTheUsersCalendarDayNotTheServers() {
        // UTC server, user in Madrid (UTC+1 on 29 Oct 2026): 23:30 UTC on the 28th is 00:30 on the 29th there.
        LocalDateTime previousSync = LocalDateTime.of(2026, 10, 28, 12, 0);
        LocalDateTime now = LocalDateTime.of(2026, 10, 28, 23, 45);
        Instant lateNight = LocalDateTime.of(2026, 10, 28, 23, 30).atZone(UTC).toInstant();

        assertThat(ExternalPlaytimeWriter.playDate(lateNight, previousSync, now, UTC, MADRID))
                .isEqualTo(LocalDate.of(2026, 10, 29));
        // No last-played time: the sync instant, also read in Madrid.
        assertThat(ExternalPlaytimeWriter.playDate(null, previousSync, now, UTC, MADRID))
                .isEqualTo(LocalDate.of(2026, 10, 29));
        // 22:30 UTC = 23:30 in Madrid: still the 28th.
        Instant evening = LocalDateTime.of(2026, 10, 28, 22, 30).atZone(UTC).toInstant();
        assertThat(ExternalPlaytimeWriter.playDate(evening, previousSync, now, UTC, MADRID))
                .isEqualTo(LocalDate.of(2026, 10, 28));
    }

    @Test
    void firstDeltaGoesToThePostgameRunOnTheLinksPlatform() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);
        GamePlatformLink link = link(game, ExternalPlatform.PSN_PS5, 60);
        Experience postgame = inProgressRun(7L, "PS5", 15.0);
        postgame.setStatus(ExperienceStatus.COMPLETADO);
        postgame.setPostgame(true);
        Experience finishedPs5 = run("PS5", 30.0);
        finishedPs5.setStatus(ExperienceStatus.COMPLETADO);
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID))
                .thenReturn(List.of(postgame, finishedPs5));

        boolean updated = writer.applySyncedTotal(link, 60 + 78, LocalDateTime.now());

        assertThat(updated).isTrue();
        assertThat(link.getExperienceId()).isEqualTo(7L);
        assertThat(postgame.getHours()).isCloseTo(16.3, within(1e-9));
        verify(experienceRepository).save(postgame);
        verify(platformService, never()).requireByLegacyCode(any());
    }

    @Test
    void androidPlayGoesToTheOnlyRunBeingPlayedOnMobileWithTheDiaryLineOnThatDay() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);
        GamePlatformLink android = link(game, ExternalPlatform.ANDROID, 30);
        Experience mobileRun = inProgressRun(7L, "MOBILE", 5.0);
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID))
                .thenReturn(List.of(mobileRun, inProgressRun(8L, "PC", 1.0)));
        LocalDate day = LocalDate.of(2026, 10, 30);
        LocalDateTime now = LocalDateTime.of(2026, 11, 2, 9, 0);

        boolean added = writer.applyObservedPlay(android, 90, day, now);

        assertThat(added).isTrue();
        assertThat(mobileRun.getHours()).isEqualTo(6.5);
        assertThat(android.getExperienceId()).isEqualTo(7L);
        assertThat(android.getLastSyncedPlaytimeMinutes()).isEqualTo(120L);
        assertThat(android.getLastSyncedAt()).isEqualTo(now);
        verify(syncedPlayRecorder).record(USER_ID, GAME_ID, 7L, day, 90);
    }

    @Test
    void androidPlayWithoutARunOnMobileCreatesTheImportedAndroidRun() {
        Game game = game(GameCategory.SINGLEPLAYER, ReviewStatus.CONFIRMED);
        GamePlatformLink android = link(game, ExternalPlatform.ANDROID, 0);
        when(platformService.requireByLegacyCode("MOBILE"))
                .thenReturn(Platform.builder().id(4L).name("Móvil").legacyCode("MOBILE").build());
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(List.of());

        writer.applyObservedPlay(android, 45, LocalDate.of(2026, 11, 1), LocalDateTime.of(2026, 11, 2, 9, 0));

        ArgumentCaptor<Experience> run = ArgumentCaptor.forClass(Experience.class);
        verify(experienceRepository).save(run.capture());
        assertThat(run.getValue().getRunLabel()).isEqualTo("Importado de Android");
        assertThat(run.getValue().getPlatform().getLegacyCode()).isEqualTo("MOBILE");
        assertThat(run.getValue().getHours()).isEqualTo(0.75);
        assertThat(run.getValue().getStatus()).isEqualTo(ExperienceStatus.EN_CURSO);
    }

    @Test
    void androidOnlinePlayCountsOnTheMobilePlatform() {
        Game game = game(GameCategory.ONLINE, ReviewStatus.CONFIRMED);
        GamePlatformLink android = link(game, ExternalPlatform.ANDROID, 0);
        when(platformService.requireByLegacyCode("MOBILE"))
                .thenReturn(Platform.builder().id(4L).name("Móvil").legacyCode("MOBILE").build());
        OnlinePlaytime stored = OnlinePlaytime.builder().userId(USER_ID).gameId(GAME_ID).totalHours(10.0).build();
        when(onlinePlaytimeRepository.findByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(Optional.of(stored));
        LocalDate day = LocalDate.of(2026, 11, 1);

        writer.applyObservedPlay(android, 120, day, LocalDateTime.of(2026, 11, 2, 9, 0));

        assertThat(stored.getTotalHours()).isEqualTo(12.0);
        assertThat(stored.getPlatformHours()).containsExactlyEntriesOf(java.util.Map.of(4L, 2.0));
        verify(syncedPlayRecorder).record(USER_ID, GAME_ID, null, day, 120);
    }

    @Test
    void androidHybridPlayBeyondTheMobileRunsGoesToOnlineHoursOnMobile() {
        Game game = game(GameCategory.HYBRID, ReviewStatus.CONFIRMED);
        GamePlatformLink android = link(game, ExternalPlatform.ANDROID, 60);
        when(platformService.requireByLegacyCode("MOBILE"))
                .thenReturn(Platform.builder().id(4L).name("Móvil").legacyCode("MOBILE").build());
        when(gamePlatformLinkRepository.findAllByUserIdAndGameId(USER_ID, GAME_ID)).thenReturn(List.of(android));
        // 1 h already logged in a run on Móvil and 3 h of PC runs (not covered by Android).
        when(experienceRepository.findAllByGameIdAndUserId(GAME_ID, USER_ID))
                .thenReturn(List.of(run("MOBILE", 1.0), run("PC", 3.0)));
        OnlinePlaytime stored = OnlinePlaytime.builder().userId(USER_ID).gameId(GAME_ID).totalHours(0.0).build();
        when(onlinePlaytimeRepository.findByGameIdAndUserId(GAME_ID, USER_ID)).thenReturn(Optional.of(stored));

        // 60 -> 180 minutes: the Android share goes from 0 h (covered by the Móvil run) to 2 h.
        boolean added = writer.applyObservedPlay(android, 120, LocalDate.of(2026, 11, 1), LocalDateTime.of(2026, 11, 2, 9, 0));

        assertThat(added).isTrue();
        assertThat(stored.getTotalHours()).isEqualTo(2.0);
        assertThat(stored.getPlatformHours()).containsExactlyEntriesOf(java.util.Map.of(4L, 2.0));
    }

    @Test
    void androidPlayOfAnUnconfirmedGameOnlyMovesTheLinkTotal() {
        Game game = game(GameCategory.ONLINE, ReviewStatus.PENDING_REVIEW);
        GamePlatformLink android = link(game, ExternalPlatform.ANDROID, 10);

        boolean added = writer.applyObservedPlay(android, 20, LocalDate.of(2026, 11, 1), LocalDateTime.of(2026, 11, 2, 9, 0));

        assertThat(added).isFalse();
        assertThat(android.getLastSyncedPlaytimeMinutes()).isEqualTo(30L);
        verify(onlinePlaytimeRepository, never()).save(any());
        verify(syncedPlayRecorder, never()).record(any(), any(), any(), any(), anyLong());
    }

    @Test
    void androidPlayWithoutNewMinutesChangesNothing() {
        Game game = game(GameCategory.ONLINE, ReviewStatus.CONFIRMED);
        GamePlatformLink android = link(game, ExternalPlatform.ANDROID, 10);

        assertThat(writer.applyObservedPlay(android, 0, LocalDate.of(2026, 11, 1), LocalDateTime.now())).isFalse();
        assertThat(android.getLastSyncedPlaytimeMinutes()).isEqualTo(10L);
        verify(syncedPlayRecorder, never()).record(any(), any(), any(), any(), anyLong());
    }

    private static Experience inProgressRun(Long id, String platformCode, double hours) {
        Experience run = run(platformCode, hours);
        run.setId(id);
        run.setRunLabel("Run 1");
        run.setStatus(ExperienceStatus.EN_CURSO);
        return run;
    }

    private static Experience run(String platformCode, double hours) {
        return Experience.builder()
                .userId(USER_ID)
                .gameId(GAME_ID)
                .hours(hours)
                .platform(Platform.builder().name(platformCode).legacyCode(platformCode).build())
                .build();
    }

    private static Game game(GameCategory category, ReviewStatus status) {
        return Game.builder().id(GAME_ID).userId(USER_ID).name("Game").category(category).reviewStatus(status).build();
    }

    private static GamePlatformLink link(Game game, ExternalPlatform platform, long minutes) {
        return GamePlatformLink.builder()
                .userId(USER_ID)
                .game(game)
                .platform(platform)
                .externalId(platform + "-id")
                .lastSyncedPlaytimeMinutes(minutes)
                .lastSyncedAt(LocalDateTime.now())
                .build();
    }

    private static Experience ps5Run(Long id, Long gameId, String label, ExperienceStatus status, double hours) {
        return Experience.builder().id(id).userId(USER_ID).gameId(gameId).runLabel(label).status(status).hours(hours)
                .platform(Platform.builder().id(3L).name("PS5").legacyCode("PS5").build()).build();
    }
}
