package com.estebanmm13.pytra_api.platformsync;

import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.games.model.ExternalPlatform;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.GameCategory;
import com.estebanmm13.pytra_api.games.model.GamePlatformLink;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.platforms.model.Platform;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SyncedDlcRunFinderTest {

    private static final long USER_ID = 1L;
    private static final long BASE_ID = 10L;

    private final ExperienceRepository experienceRepository = mock(ExperienceRepository.class);
    private final SyncedDlcRunFinder finder = new SyncedDlcRunFinder(experienceRepository, mock(GameRepository.class));

    private final Game base = Game.builder().id(BASE_ID).userId(USER_ID)
            .category(GameCategory.SINGLEPLAYER).reviewStatus(ReviewStatus.CONFIRMED).build();
    private final Experience dlc = run("Run 1", ExperienceStatus.EN_CURSO, "PS5");

    @Test
    void theOnlyDlcRunBeingPlayedIsFoundWhenTheBaseGameIsNotBeingPlayed() {
        dlcRuns(dlc, run("Old", ExperienceStatus.COMPLETADO, "PS5"), run("Other", ExperienceStatus.EN_CURSO, "PC"));

        baseRuns();
        assertThat(finder.findFor(link(ExternalPlatform.PSN_PS5))).contains(dlc);
        baseRuns(run("Run 1", ExperienceStatus.COMPLETADO, "PS5"), run("Run 2", ExperienceStatus.EN_CURSO, "PC"));
        assertThat(finder.findFor(link(ExternalPlatform.PSN_PS5))).contains(dlc);
    }

    @Test
    void theRunTheSyncCreatedDoesNotMeanTheBaseGameIsBeingPlayed() {
        dlcRuns(dlc);
        baseRuns(run("Importado de PlayStation", ExperienceStatus.EN_CURSO, "PS5"));

        assertThat(finder.findFor(link(ExternalPlatform.PSN_PS5))).contains(dlc);
    }

    @Test
    void nothingIsFoundWhileTheBaseGameIsBeingPlayedToo() {
        dlcRuns(dlc);
        baseRuns(run("Run 1", ExperienceStatus.EN_CURSO, "PS5"));
        assertThat(finder.findFor(link(ExternalPlatform.PSN_PS5))).isEmpty();

        Experience postgame = run("Run 1", ExperienceStatus.COMPLETADO, "PS5");
        postgame.setPostgame(true);
        baseRuns(postgame);
        assertThat(finder.findFor(link(ExternalPlatform.PSN_PS5))).isEmpty();
    }

    @Test
    void nothingIsFoundWithSeveralDlcRunsBeingPlayed() {
        dlcRuns(dlc, run("Run 1", ExperienceStatus.EN_CURSO, "PS5"));
        assertThat(finder.findFor(link(ExternalPlatform.PSN_PS5))).isEmpty();
    }

    @Test
    void onlyConfirmedSingleplayerGamesOnSteamAndPlayStationAreRouted() {
        dlcRuns(dlc);
        // Android takes its hours back from the link's own run on a reset: they must stay there.
        assertThat(finder.findFor(link(ExternalPlatform.ANDROID))).isEmpty();
        base.setCategory(GameCategory.HYBRID);
        assertThat(finder.findFor(link(ExternalPlatform.PSN_PS5))).isEmpty();
        base.setCategory(GameCategory.SINGLEPLAYER);
        base.setReviewStatus(ReviewStatus.PENDING_REVIEW);
        assertThat(finder.findFor(link(ExternalPlatform.PSN_PS5))).isEmpty();
    }

    private void dlcRuns(Experience... runs) {
        when(experienceRepository.findUnlinkedDlcRuns(eq(USER_ID), eq(BASE_ID), any())).thenReturn(List.of(runs));
    }

    private void baseRuns(Experience... runs) {
        when(experienceRepository.findAllByGameIdAndUserId(BASE_ID, USER_ID)).thenReturn(List.of(runs));
    }

    private GamePlatformLink link(ExternalPlatform platform) {
        return GamePlatformLink.builder().userId(USER_ID).game(base).platform(platform).externalId("x").build();
    }

    private static Experience run(String label, ExperienceStatus status, String platform) {
        return Experience.builder().userId(USER_ID).runLabel(label).status(status).hours(1.0)
                .platform(Platform.builder().name(platform).legacyCode(platform).build()).build();
    }
}
