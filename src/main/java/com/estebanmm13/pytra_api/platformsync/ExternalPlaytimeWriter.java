package com.estebanmm13.pytra_api.platformsync;

import com.estebanmm13.pytra_api.config.AppTimeZone;
import com.estebanmm13.pytra_api.diary.service.SyncedPlayRecorder;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.experiences.model.OnlinePlatformHours;
import com.estebanmm13.pytra_api.experiences.model.OnlinePlaytime;
import com.estebanmm13.pytra_api.platforms.model.Platform;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRepository;
import com.estebanmm13.pytra_api.experiences.service.hybridPlaytime.HybridPlaytimeReconciler;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.GameCategory;
import com.estebanmm13.pytra_api.games.model.GamePlatformLink;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.platforms.service.PlatformService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Writes hours reported by an external platform (Steam, PSN) into the user's data. Must run inside
 * the caller's transaction.
 *
 * <p>Synced hours are never spread over several Experiences: platforms only report one cumulative
 * total per title, so there is no way to know which run an hour belongs to. Instead:
 * <ul>
 *   <li>SINGLEPLAYER: each link keeps ONE "canonical" Experience up to date
 *       (GamePlatformLink.experienceId). When the game already has exactly one in-progress run on the
 *       link's platform, that run is adopted; otherwise a separate run is created, labelled, noted and
 *       placed on the catalog platform given by {@link ImportedRunSource}. Play reported while only a DLC of
 *       the game is being played goes to the DLC's run instead ({@link SyncedDlcRunFinder}).</li>
 *   <li>ONLINE: hours go to OnlinePlaytime, which is already a single total per game.</li>
 *   <li>HYBRID: hours go to OnlinePlaytime too, minus the hours of the runs logged on the linked
 *       platforms (the platform total already includes them). See {@link HybridPlaytimeReconciler}.</li>
 * </ul>
 * Every positive delta of a confirmed game is also recorded in the diary as a record-only auto line
 * ({@link SyncedPlayRecorder}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExternalPlaytimeWriter {

    private final ExperienceRepository experienceRepository;
    private final OnlinePlaytimeRepository onlinePlaytimeRepository;
    private final PlatformService platformService;
    private final HybridPlaytimeReconciler hybridPlaytimeReconciler;
    private final SyncedPlayRecorder syncedPlayRecorder;
    private final AppTimeZone appTimeZone;
    private final SyncedDlcRunFinder syncedDlcRunFinder;

    /**
     * Moves the link's baseline to the platform's current total. Managed entities are dirty-checked,
     * so a link whose playtime did not change is not written at all.
     *
     * @return true when hours were added to a confirmed game
     */
    public boolean applySyncedTotal(GamePlatformLink link, long currentMinutes, LocalDateTime now) {
        long baselineMinutes = link.getLastSyncedPlaytimeMinutes();
        if (currentMinutes == baselineMinutes) {
            return false;
        }

        LocalDateTime previousSyncAt = link.getLastSyncedAt();
        link.setLastSyncedPlaytimeMinutes(currentMinutes);
        link.setLastSyncedAt(now);

        // Negative delta (refund, lost family-sharing access, platform-side reset): only move the
        // baseline down. Never subtract from the user's data, and never re-add the old hours later.
        if (currentMinutes < baselineMinutes) {
            return false;
        }

        // PENDING_REVIEW games only track the baseline: confirm imports the full total at once.
        Game game = link.getGame();
        if (game.getReviewStatus() != ReviewStatus.CONFIRMED) {
            return false;
        }
        long deltaMinutes = currentMinutes - baselineMinutes;
        Optional<Experience> dlcRun = syncedDlcRunFinder.findFor(link);
        if (dlcRun.isPresent()) {
            // The link keeps its own run: once the DLC is finished, later play is the base game's again.
            Experience run = dlcRun.get();
            run.setHours(run.getHours() + deltaMinutes / 60.0);
            experienceRepository.save(run);
            playDays(link.getLastPlayedAt(), previousSyncAt, now, deltaMinutes, ZoneId.systemDefault(), appTimeZone.zone())
                    .forEach((day, minutes) ->
                            syncedPlayRecorder.record(link.getUserId(), run.getGameId(), run.getId(), day, minutes));
            return true;
        }
        long recordMinutes = applyDelta(link, game, baselineMinutes, deltaMinutes, now);
        recordInDiary(link, game, recordMinutes, previousSyncAt, now);
        return recordMinutes > 0;
    }

    /**
     * Applies {@code deltaMinutes} of play observed on a known {@code day} (Android reports usage per local
     * day, so no last-played guess is needed): the link's total grows by the delta and the hours go where
     * {@link #applySyncedTotal} would put them (canonical run, online playtime or hybrid share), with the
     * diary line on {@code day}.
     *
     * @return true when hours were added to a confirmed game
     */
    public boolean applyObservedPlay(GamePlatformLink link, long deltaMinutes, LocalDate day, LocalDateTime now) {
        if (deltaMinutes <= 0) {
            return false;
        }
        long baselineMinutes = link.getLastSyncedPlaytimeMinutes();
        link.setLastSyncedPlaytimeMinutes(baselineMinutes + deltaMinutes);
        link.setLastSyncedAt(now);

        Game game = link.getGame();
        if (game.getReviewStatus() != ReviewStatus.CONFIRMED) {
            return false;
        }
        long recordMinutes = applyDelta(link, game, baselineMinutes, deltaMinutes, now);
        recordInDiary(link, game, recordMinutes, day);
        return recordMinutes > 0;
    }

    /**
     * Adds a positive delta where it belongs and returns the minutes the game actually got, which is what the
     * diary records so its line dates exactly those hours: all of them, or for a HYBRID game only the rise of
     * its online share (the rest is already inside its runs on the synced platform).
     */
    private long applyDelta(GamePlatformLink link, Game game, long baselineMinutes, long deltaMinutes,
                            LocalDateTime now) {
        if (game.getCategory() == GameCategory.HYBRID) {
            return Math.round(hybridPlaytimeReconciler.applySyncedChangeHours(link, baselineMinutes, now) * 60);
        }
        return addDelta(link, game, deltaMinutes / 60.0, now) ? deltaMinutes : 0;
    }

    /**
     * Records the observed play in the diary (record only: the hours were just added above). Only deltas of a
     * confirmed, categorised game reach this point, so the first import of a title (its link created with
     * the whole history as baseline, or the confirm-time import) never lands in the diary. The recorder
     * writes after the sync's transaction commits, in its own one: a diary failure never undoes the sync.
     */
    private void recordInDiary(GamePlatformLink link, Game game, long deltaMinutes,
                               LocalDateTime previousSyncAt, LocalDateTime now) {
        if (game.getCategory() == null || deltaMinutes <= 0) {
            return;
        }
        playDays(link.getLastPlayedAt(), previousSyncAt, now, deltaMinutes, ZoneId.systemDefault(), appTimeZone.zone())
                .forEach((day, minutes) -> recordInDiary(link, game, minutes, day));
    }

    private void recordInDiary(GamePlatformLink link, Game game, long deltaMinutes, LocalDate day) {
        if (game.getCategory() == null || deltaMinutes <= 0) {
            return;
        }
        // SINGLEPLAYER hours went to the link's canonical run (set by addDelta); ONLINE/HYBRID ones to the
        // online playtime.
        Long run = game.getCategory() == GameCategory.SINGLEPLAYER ? link.getExperienceId() : null;
        syncedPlayRecorder.record(link.getUserId(), game.getId(), run, day, deltaMinutes);
    }

    /**
     * The calendar day (in {@code appZone}, the users' zone) the play ended: the platform's last-played
     * time when it falls between the previous sync and now (a stale or skewed value says nothing about this
     * delta), otherwise the sync time. {@code previousSyncAt} and {@code now} are server-zone LocalDateTimes,
     * like every other timestamp of the sync.
     */
    static LocalDate playDate(Instant lastPlayedAt, LocalDateTime previousSyncAt, LocalDateTime now,
                              ZoneId serverZone, ZoneId appZone) {
        return LocalDate.ofInstant(playEnd(lastPlayedAt, previousSyncAt, now, serverZone), appZone);
    }

    /**
     * The {@code minutes} of play split by calendar day (in {@code appZone}), oldest first. Platforms only
     * report a cumulative total and one last-played time, so the play is taken as one continuous session
     * ending at {@link #playDate}'s instant and starting no earlier than the previous sync: a session from
     * 23:00 to 01:30 gives 60 minutes to the first day and 90 to the second. The minutes always add up to
     * {@code minutes}.
     */
    static Map<LocalDate, Long> playDays(Instant lastPlayedAt, LocalDateTime previousSyncAt, LocalDateTime now,
                                         long minutes, ZoneId serverZone, ZoneId appZone) {
        Map<LocalDate, Long> days = new LinkedHashMap<>();
        if (minutes <= 0) {
            return days;
        }
        Instant end = playEnd(lastPlayedAt, previousSyncAt, now, serverZone);
        Instant start = end.minus(Duration.ofMinutes(minutes));
        if (previousSyncAt != null) {
            Instant previousSync = previousSyncAt.atZone(serverZone).toInstant();
            if (previousSync.isAfter(start) && previousSync.isBefore(end)) {
                start = previousSync;
            }
        }
        LocalDate lastDay = LocalDate.ofInstant(end, appZone);
        long sessionSeconds = Duration.between(start, end).getSeconds();
        long given = 0;
        for (LocalDate day = LocalDate.ofInstant(start, appZone); day.isBefore(lastDay); day = day.plusDays(1)) {
            Instant dayStart = day.atStartOfDay(appZone).toInstant();
            Instant dayEnd = day.plusDays(1).atStartOfDay(appZone).toInstant();
            long seconds = Duration.between(dayStart.isAfter(start) ? dayStart : start, dayEnd).getSeconds();
            long dayMinutes = Math.round((double) minutes * seconds / sessionSeconds);
            if (dayMinutes > 0) {
                days.put(day, dayMinutes);
                given += dayMinutes;
            }
        }
        // The last day takes the rest, so rounding never loses or adds a minute.
        if (minutes - given > 0) {
            days.put(lastDay, minutes - given);
        }
        return days;
    }

    /**
     * When the play ended: the platform's last-played time when it falls between the previous sync and now,
     * otherwise the sync time.
     */
    private static Instant playEnd(Instant lastPlayedAt, LocalDateTime previousSyncAt, LocalDateTime now,
                                   ZoneId serverZone) {
        Instant syncedAt = now.atZone(serverZone).toInstant();
        if (lastPlayedAt != null) {
            boolean afterPreviousSync = previousSyncAt == null
                    || !lastPlayedAt.isBefore(previousSyncAt.atZone(serverZone).toInstant());
            if (afterPreviousSync && !lastPlayedAt.isAfter(syncedAt)) {
                return lastPlayedAt;
            }
        }
        return syncedAt;
    }

    /**
     * Confirm-time import of the whole synced total of every link of the game (one game can be
     * linked to Steam and to the PS4 and PS5 versions on PSN at the same time).
     *
     * <p>SINGLEPLAYER: each link gets its canonical Experience with its own total, on its own platform. An
     * adopted in-progress run keeps max(its hours, the synced total): its hours most likely already
     * include (part of) the synced ones, like the ONLINE rule below.
     *
     * <p>ONLINE/HYBRID rule: the user may already have typed an OnlinePlaytime by hand for this game,
     * and that number most likely already includes (part of) the synced hours. Adding the synced total
     * on top would double count, so the total becomes max(existing, synced hours). From then on only
     * changes reported by later syncs are applied. For ONLINE the synced hours are the sum of the links'
     * totals; for HYBRID they are the synced share, without the runs already logged on the linked
     * platforms ({@link HybridPlaytimeReconciler}).
     */
    public void importTotalsOnConfirm(List<GamePlatformLink> links, Game game) {
        if (links.isEmpty()) {
            return;
        }

        if (game.getCategory() == GameCategory.SINGLEPLAYER) {
            for (GamePlatformLink link : links) {
                if (findCanonicalExperience(link).isPresent()) {
                    continue;
                }
                double syncedHours = link.getLastSyncedPlaytimeMinutes() / 60.0;
                Optional<Experience> inProgress = findAdoptableRun(link, game.getId());
                if (inProgress.isPresent()) {
                    Experience run = inProgress.get();
                    run.setHours(Math.max(run.getHours(), syncedHours));
                    experienceRepository.save(run);
                    link.setExperienceId(run.getId());
                } else {
                    createCanonicalExperience(link, game.getId(), syncedHours);
                }
            }
            return;
        }

        double syncedTotalHours = game.getCategory() == GameCategory.HYBRID
                ? hybridPlaytimeReconciler.shareOf(game, links)
                : links.stream().mapToLong(GamePlatformLink::getLastSyncedPlaytimeMinutes).sum() / 60.0;
        LocalDateTime lastSyncedAt = links.stream()
                .map(GamePlatformLink::getLastSyncedAt)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);

        OnlinePlaytime onlinePlaytime = findOrNewOnlinePlaytime(game.getUserId(), game.getId());
        double imported = syncedTotalHours - onlinePlaytime.getTotalHours();
        onlinePlaytime.setTotalHours(Math.max(onlinePlaytime.getTotalHours(), syncedTotalHours));
        // The hours added on top of the typed ones go to each link's platform, by its share of the synced minutes.
        long linkedMinutes = links.stream().mapToLong(GamePlatformLink::getLastSyncedPlaytimeMinutes).sum();
        if (imported > 0 && linkedMinutes > 0) {
            for (GamePlatformLink link : links) {
                OnlinePlatformHours.add(onlinePlaytime, catalogPlatformOf(link),
                        imported * link.getLastSyncedPlaytimeMinutes() / linkedMinutes);
            }
        }
        onlinePlaytime.setLastSessionAt(lastSyncedAt);
        onlinePlaytimeRepository.save(onlinePlaytime);
    }

    /**
     * Adds hours played since the previous sync to a confirmed game.
     *
     * @return false when nothing was written (game without category yet)
     */
    public boolean addDelta(GamePlatformLink link, Game game, double hoursToAdd, LocalDateTime sessionAt) {
        GameCategory category = game.getCategory();
        if (category == null) {
            log.debug("GamePlatformLink {} has no category yet; delta not applied", link.getId());
            return false;
        }

        if (category == GameCategory.SINGLEPLAYER) {
            Optional<Experience> canonical = findCanonicalExperience(link)
                    .or(() -> adoptInProgressRun(link, game.getId()));
            if (canonical.isPresent()) {
                Experience experience = canonical.get();
                experience.setHours(experience.getHours() + hoursToAdd);
                experienceRepository.save(experience);
            } else {
                // Game confirmed outside the sync flow, linked by name, or its canonical run was
                // deleted: start a new canonical run holding only the hours tracked from now on.
                createCanonicalExperience(link, game.getId(), hoursToAdd);
            }
            return true;
        }

        OnlinePlaytime onlinePlaytime = findOrNewOnlinePlaytime(link.getUserId(), game.getId());
        onlinePlaytime.setTotalHours(onlinePlaytime.getTotalHours() + hoursToAdd);
        OnlinePlatformHours.add(onlinePlaytime, catalogPlatformOf(link), hoursToAdd);
        onlinePlaytime.setLastSessionAt(sessionAt);
        onlinePlaytimeRepository.save(onlinePlaytime);
        return true;
    }

    private Optional<Experience> findCanonicalExperience(GamePlatformLink link) {
        if (link.getExperienceId() == null) return Optional.empty();
        return experienceRepository.findByIdAndUserId(link.getExperienceId(), link.getUserId());
    }

    /** Adopts the game's only in-progress run on the link's platform as the link's canonical run. */
    private Optional<Experience> adoptInProgressRun(GamePlatformLink link, Long gameId) {
        Optional<Experience> run = findAdoptableRun(link, gameId);
        run.ifPresent(experience -> link.setExperienceId(experience.getId()));
        return run;
    }

    /**
     * The game's run the user is playing (in progress or in its postgame) on the link's platform, when there
     * is exactly one. With none or
     * several there is no telling which run the hours belong to, so a canonical run is created instead.
     */
    private Optional<Experience> findAdoptableRun(GamePlatformLink link, Long gameId) {
        ImportedRunSource source = ImportedRunSource.of(link.getPlatform());
        List<Experience> inProgress = experienceRepository.findAllByGameIdAndUserId(gameId, link.getUserId()).stream()
                .filter(run -> run.isBeingPlayed() && source.isOnPlatform(run))
                .toList();
        return inProgress.size() == 1 ? Optional.of(inProgress.getFirst()) : Optional.empty();
    }

    private void createCanonicalExperience(GamePlatformLink link, Long gameId, double hours) {
        ImportedRunSource source = ImportedRunSource.of(link.getPlatform());
        Experience experience = experienceRepository.save(Experience.builder()
                .userId(link.getUserId())
                .gameId(gameId)
                .runLabel(source.runLabel())
                .status(ExperienceStatus.EN_CURSO)
                .hours(hours)
                .platform(platformService.requireByLegacyCode(source.platformLegacyCode()))
                .platinum(false)
                .fullCompletion(false)
                .replay(false)
                .notes(source.note())
                .build());
        link.setExperienceId(experience.getId());
    }

    /** Catalog platform of a link's hours (Steam: PC; PSN: the PS4 or PS5 version; Android: Móvil); null when unknown. */
    private Platform catalogPlatformOf(GamePlatformLink link) {
        return catalogPlatformOf(link, platformService);
    }

    public static Platform catalogPlatformOf(GamePlatformLink link, PlatformService platformService) {
        return switch (link.getPlatform()) {
            case STEAM, PSN_PS4, PSN_PS5, ANDROID ->
                    platformService.requireByLegacyCode(ImportedRunSource.of(link.getPlatform()).platformLegacyCode());
            default -> null;
        };
    }

    private OnlinePlaytime findOrNewOnlinePlaytime(Long userId, Long gameId) {
        return onlinePlaytimeRepository.findByGameIdAndUserId(gameId, userId)
                .orElseGet(() -> OnlinePlaytime.builder().userId(userId).gameId(gameId).totalHours(0.0).build());
    }
}
