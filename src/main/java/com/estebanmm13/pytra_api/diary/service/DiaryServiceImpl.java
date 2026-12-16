package com.estebanmm13.pytra_api.diary.service;

import com.estebanmm13.pytra_api.diary.dto.DiaryLinkedGameDto;
import com.estebanmm13.pytra_api.experiences.service.hybridPlaytime.SyncedOnlineHours;
import com.estebanmm13.pytra_api.games.model.GamePlatformLink;
import com.estebanmm13.pytra_api.platforms.model.Platform;
import com.estebanmm13.pytra_api.platforms.repository.PlatformRepository;
import java.util.TreeMap;
import com.estebanmm13.pytra_api.diary.dto.DiaryDayRequestDto;
import com.estebanmm13.pytra_api.diary.dto.DiaryDayResponseDto;
import com.estebanmm13.pytra_api.diary.dto.DiaryGameRequestDto;
import com.estebanmm13.pytra_api.diary.dto.DiaryGameResponseDto;
import com.estebanmm13.pytra_api.diary.dto.GameDiaryDayResponseDto;
import com.estebanmm13.pytra_api.diary.model.DiaryEntry;
import com.estebanmm13.pytra_api.diary.model.DiaryEntryGame;
import com.estebanmm13.pytra_api.diary.repository.DiaryEntryGameRepository;
import com.estebanmm13.pytra_api.diary.repository.DiaryEntryRepository;
import com.estebanmm13.pytra_api.error.InvalidRequestException;
import com.estebanmm13.pytra_api.error.ResourceNotFoundException;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.experiences.service.experienceService.ExperienceService;
import com.estebanmm13.pytra_api.experiences.service.onlinePlaytimeService.OnlinePlaytimeService;
import com.estebanmm13.pytra_api.experiences.validation.RunDateLimits;
import com.estebanmm13.pytra_api.games.model.ExternalPlatform;
import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.model.GameCategory;
import com.estebanmm13.pytra_api.games.repository.GamePlatformLinkRepository;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.platformsync.SyncedDlcRunFinder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The play diary. Hours of a diary game are ADDED to the game's data, inside the same transaction:
 * <ul>
 *   <li>ONLINE games: to the online playtime (row created when missing).</li>
 *   <li>Games linked to a sync (Steam, PSN, Android): a line on a platform the sync covers (Steam: PC, PSN:
 *   PS4/PS5, Android: mobile) is kept in the diary only, as the sync counts that playtime; on any other
 *   platform (or with {@code outsideSync}) its hours are added like any game's. A line whose platform is
 *   unknown is only recorded. A line already counted before the game was linked keeps counting.</li>
 *   <li>Other games: to one run: the one sent, else the one the line already used, else the only run in
 *   progress; otherwise 400 {@value InvalidRequestException#DIARY_RUN_REQUIRED}.</li>
 * </ul>
 * Editing applies only the difference, moving the hours when the target changes; deleting subtracts. Run
 * hours change through {@link ExperienceService#addHours} (the reconciled run save) and online hours through
 * {@link OnlinePlaytimeService#addHours}, both clamped at 0.
 */
@Service
@RequiredArgsConstructor
public class DiaryServiceImpl implements DiaryService {

    static final Set<ExternalPlatform> SYNCED_PLATFORMS =
            EnumSet.of(ExternalPlatform.STEAM, ExternalPlatform.PSN, ExternalPlatform.PSN_PS4, ExternalPlatform.PSN_PS5,
                    ExternalPlatform.ANDROID);
    static final int MAX_RANGE_DAYS = 400;

    private final DiaryEntryRepository diaryEntryRepository;
    private final DiaryEntryGameRepository diaryEntryGameRepository;
    private final GameRepository gameRepository;
    private final ExperienceRepository experienceRepository;
    private final GamePlatformLinkRepository gamePlatformLinkRepository;
    private final ExperienceService experienceService;
    private final OnlinePlaytimeService onlinePlaytimeService;
    private final PlatformRepository platformRepository;
    private final SyncedDlcRunFinder syncedDlcRunFinder;

    /**
     * Where a line's hours were added: a run, or the online playtime ({@code experienceId == null}), on
     * {@code platformId} when the line names its online platform.
     */
    private record Target(Long experienceId, Long platformId) {
        static Target run(Long experienceId) {
            return new Target(experienceId, null);
        }

        static Target online(Long platformId) {
            return new Target(null, platformId);
        }
    }

    /**
     * A requested game once validated: where its hours go (null = nowhere), the run to remember and whether
     * the line stays a sync-written auto line.
     */
    private record ResolvedGame(DiaryGameRequestDto request, Target target, Long experienceId, boolean autoSynced) {
        ResolvedGame(DiaryGameRequestDto request, Target target, Long experienceId) {
            this(request, target, experienceId, false);
        }
    }

    @Override
    public List<DiaryDayResponseDto> findRange(LocalDate from, LocalDate to, Long userId) {
        if (from == null || to == null || from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_RANGE_DAYS) {
            throw new InvalidRequestException(InvalidRequestException.INVALID_DIARY_RANGE);
        }
        List<DiaryEntry> entries = diaryEntryRepository
                .findAllByUserIdAndEntryDateBetweenOrderByEntryDateAsc(userId, from, to).stream()
                .filter(entry -> !entry.getGames().isEmpty() || entry.getNote() != null)
                .toList();
        return toResponses(entries, userId);
    }

    @Override
    public DiaryDayResponseDto findDay(LocalDate date, Long userId) {
        DiaryEntry entry = diaryEntryRepository.findByUserIdAndEntryDate(userId, date)
                .orElseThrow(() -> new ResourceNotFoundException("Diary entry not found"));
        return toResponses(List.of(entry), userId).get(0);
    }

    @Override
    @Transactional
    public Optional<DiaryDayResponseDto> saveDay(LocalDate date, DiaryDayRequestDto request, Long userId) {
        requireValidDate(date);
        List<DiaryGameRequestDto> requested = request.getGames() == null ? List.of() : request.getGames();
        String note = trimToNull(request.getNote());
        requireDistinctGames(requested);

        Optional<DiaryEntry> existing = diaryEntryRepository.findByUserIdAndEntryDate(userId, date);
        if (requested.isEmpty() && note == null) {
            existing.ifPresent(entry -> removeEntry(entry, userId));
            return Optional.empty();
        }

        Map<Long, DiaryEntryGame> oldLines = existing.map(entry -> entry.getGames().stream()
                        .collect(Collectors.toMap(DiaryEntryGame::getGameId, Function.identity())))
                .orElseGet(Map::of);
        // Everything is validated before any hour moves, so a refused request changes nothing.
        List<ResolvedGame> resolved = resolveGames(requested, oldLines, userId);
        Set<Long> requestedIds = requested.stream().map(DiaryGameRequestDto::getGameId).collect(Collectors.toSet());

        for (DiaryEntryGame old : oldLines.values()) {
            if (!requestedIds.contains(old.getGameId())) {
                moveHours(old.getGameId(), old, null, BigDecimal.ZERO, userId);
            }
        }
        for (ResolvedGame game : resolved) {
            Long gameId = game.request().getGameId();
            moveHours(gameId, oldLines.get(gameId), game.target(), game.request().getHours(), userId);
        }

        DiaryEntry entry = existing.orElseGet(() -> DiaryEntry.builder().userId(userId).entryDate(date).build());
        entry.setNote(note);
        writeLines(entry, resolved);
        diaryEntryRepository.save(entry);
        return Optional.of(toResponses(List.of(entry), userId).get(0));
    }

    @Override
    @Transactional
    public void deleteDay(LocalDate date, Long userId) {
        DiaryEntry entry = diaryEntryRepository.findByUserIdAndEntryDate(userId, date)
                .orElseThrow(() -> new ResourceNotFoundException("Diary entry not found"));
        removeEntry(entry, userId);
    }

    @Override
    public List<GameDiaryDayResponseDto> findByGame(Long gameId, Long userId) {
        requireOwnedGame(gameId, userId);
        return diaryEntryGameRepository.findAllByUserIdAndGameIdLatestFirst(userId, gameId).stream()
                .map(line -> new GameDiaryDayResponseDto(line.getEntry().getEntryDate(), line.getHours(),
                        line.getNote(), line.getExperienceId(), line.isCountsHours(), line.isAutoSynced()))
                .toList();
    }

    private List<ResolvedGame> resolveGames(List<DiaryGameRequestDto> requested, Map<Long, DiaryEntryGame> oldLines,
                                            Long userId) {
        Map<Long, Set<String>> coverage = syncCoverage(userId);
        List<ResolvedGame> resolved = new ArrayList<>();
        Map<String, String> runErrors = new LinkedHashMap<>();
        Map<String, String> platformErrors = new LinkedHashMap<>();
        for (int i = 0; i < requested.size(); i++) {
            DiaryGameRequestDto game = requested.get(i);
            Game owned = requireOwnedGame(game.getGameId(), userId);
            String field = "games[" + i + "].experienceId";
            DiaryEntryGame oldLine = oldLines.get(game.getGameId());

            // A sync-written line holds hours the sync already added, to its run or (no run) to the online
            // playtime, even after the game was unlinked. It stays an auto line: an edit moves only the
            // difference there (see moveHours), a new run takes its hours along, and later syncs of the day
            // keep merging into it, so the line always dates exactly the hours it put in the game.
            if (oldLine != null && oldLine.isAutoSynced()) {
                Long run = game.getExperienceId() != null ? game.getExperienceId() : oldLine.getExperienceId();
                if (game.getExperienceId() != null && !isRunOf(run, game.getGameId(), userId)) {
                    runErrors.put(field, InvalidRequestException.INVALID_DIARY_RUN);
                }
                resolved.add(new ResolvedGame(game, run != null ? Target.run(run) : Target.online(null), run, true));
                continue;
            }

            // A line counted before the game was linked keeps counting: the link absorbed those hours
            // (max on confirm, then only later deltas), so giving them back would lose them.
            Set<String> covered = coverage.get(game.getGameId());
            if (covered != null && (oldLine == null || !oldLine.isCountsHours())
                    && !takesSyncedHours(owned, requested, oldLines, userId)) {
                resolved.add(resolveLinked(owned, game, oldLine, covered, i, userId, runErrors, platformErrors));
                continue;
            }
            if (goesOnline(owned, game, oldLine)) {
                Long platform = pickOnlinePlatform(game, oldLine, userId, "games[" + i + "].platformId", platformErrors);
                resolved.add(new ResolvedGame(game, Target.online(platform), null));
                continue;
            }

            List<Experience> runs = experienceRepository.findAllByGameIdAndUserId(game.getGameId(), userId);
            Long run = pickRun(game, oldLine, runs);
            if (run == null) {
                runErrors.put(field, game.getExperienceId() != null
                        ? InvalidRequestException.INVALID_DIARY_RUN
                        : InvalidRequestException.DIARY_RUN_REQUIRED);
            }
            resolved.add(new ResolvedGame(game, Target.run(run), run));
        }
        if (!runErrors.isEmpty()) {
            String code = runErrors.containsValue(InvalidRequestException.DIARY_RUN_REQUIRED)
                    ? InvalidRequestException.DIARY_RUN_REQUIRED
                    : InvalidRequestException.INVALID_DIARY_RUN;
            throw new InvalidRequestException(code, runErrors);
        }
        if (!platformErrors.isEmpty()) {
            String code = platformErrors.containsValue(InvalidRequestException.DIARY_PLATFORM_REQUIRED)
                    ? InvalidRequestException.DIARY_PLATFORM_REQUIRED
                    : InvalidRequestException.INVALID_PLATFORM;
            throw new InvalidRequestException(code, platformErrors);
        }
        return resolved;
    }

    /**
     * True when the request moves synced hours between a base game and its DLC: the day's auto line of the
     * other one is dropped or lowered. Those hours leave that game, so this line has to count them.
     */
    private boolean takesSyncedHours(Game owned, List<DiaryGameRequestDto> requested,
                                     Map<Long, DiaryEntryGame> oldLines, Long userId) {
        return oldLines.values().stream()
                .filter(old -> old.isAutoSynced() && !old.getGameId().equals(owned.getId()))
                .filter(old -> requested.stream()
                        .filter(game -> game.getGameId().equals(old.getGameId()))
                        .allMatch(game -> game.getHours().compareTo(old.getHours()) < 0))
                .anyMatch(old -> isBaseGameOf(old.getGameId(), owned)
                        || gameRepository.findByIdAndUserId(old.getGameId(), userId)
                        .filter(other -> isBaseGameOf(owned.getId(), other)).isPresent());
    }

    private static boolean isBaseGameOf(Long baseGameId, Game dlc) {
        return dlc.getParentGame() != null && baseGameId.equals(dlc.getParentGame().getId());
    }

    /**
     * A line of a synced game: placed like any line, but its hours only count when its platform (the online one,
     * or the run's) is not one the sync covers, or was played outside it. Missing run or platform: recorded only.
     */
    private ResolvedGame resolveLinked(Game owned, DiaryGameRequestDto game, DiaryEntryGame oldLine,
                                       Set<String> covered, int i, Long userId, Map<String, String> runErrors,
                                       Map<String, String> platformErrors) {
        boolean outside = Boolean.TRUE.equals(game.getOutsideSync());
        if (goesOnline(owned, game, oldLine)) {
            Map<String, String> errors = new LinkedHashMap<>();
            Long platformId = pickOnlinePlatform(game, oldLine, userId, "games[" + i + "].platformId", errors);
            if (errors.containsValue(InvalidRequestException.INVALID_PLATFORM)) {
                platformErrors.putAll(errors);
            }
            Platform platform = platformId == null || !errors.isEmpty()
                    ? null : platformRepository.findById(platformId).orElse(null);
            boolean counts = platform != null && (outside || !isCovered(platform, covered));
            return new ResolvedGame(game, counts ? Target.online(platformId) : null, null);
        }
        String field = "games[" + i + "].experienceId";
        List<Experience> runs = experienceRepository.findAllByGameIdAndUserId(game.getGameId(), userId);
        Long runId = pickRun(game, oldLine, runs);
        if (game.getExperienceId() != null && runId == null) {
            runErrors.put(field, InvalidRequestException.INVALID_DIARY_RUN);
            return new ResolvedGame(game, null, game.getExperienceId());
        }
        Platform platform = runs.stream().filter(run -> run.getId().equals(runId)).findFirst()
                .map(Experience::getPlatform).orElse(null);
        // A HYBRID run on a covered platform is already split from the synced total: never count it again.
        boolean outsideApplies = outside && owned.getCategory() != GameCategory.HYBRID;
        boolean counts = platform != null && (outsideApplies || !isCovered(platform, covered));
        return new ResolvedGame(game, counts ? Target.run(runId) : null, runId);
    }

    private static boolean isCovered(Platform platform, Set<String> covered) {
        return platform.getLegacyCode() != null && covered.contains(platform.getLegacyCode().toUpperCase());
    }

    /**
     * Synced games of the user with the seeded platform codes their links cover (possibly none), and the DLCs
     * whose hours the sync counts through their base game.
     */
    private Map<Long, Set<String>> syncCoverage(Long userId) {
        List<GamePlatformLink> links =
                gamePlatformLinkRepository.findAllByUserIdAndPlatformInWithGame(userId, SYNCED_PLATFORMS);
        Map<Long, Set<String>> coverage = new HashMap<>();
        if (links == null) {
            return coverage;
        }
        for (GamePlatformLink link : links) {
            coverage.computeIfAbsent(link.getGame().getId(), id -> new HashSet<>())
                    .addAll(SyncedOnlineHours.coveredLegacyCodes(link.getPlatform()));
        }
        for (SyncedDlcRunFinder.DlcLink dlc : syncedDlcRunFinder.findAll(userId, links)) {
            coverage.computeIfAbsent(dlc.dlcGameId(), id -> new HashSet<>())
                    .addAll(SyncedOnlineHours.coveredLegacyCodes(dlc.link().getPlatform()));
        }
        return coverage;
    }

    @Override
    public List<DiaryLinkedGameDto> findLinkedGames(Long userId) {
        List<GamePlatformLink> links =
                gamePlatformLinkRepository.findAllByUserIdAndPlatformInWithGame(userId, SYNCED_PLATFORMS);
        if (links == null || links.isEmpty()) {
            return List.of();
        }
        Map<Long, Set<SyncedOnlineHours.Source>> sources = new TreeMap<>();
        for (GamePlatformLink link : links) {
            addSource(sources, link.getGame().getId(), link);
        }
        for (SyncedDlcRunFinder.DlcLink dlc : syncedDlcRunFinder.findAll(userId, links)) {
            addSource(sources, dlc.dlcGameId(), dlc.link());
        }
        List<Platform> catalog = platformRepository.findAll();
        List<DiaryLinkedGameDto> result = new ArrayList<>();
        sources.forEach((gameId, gameSources) -> {
            List<DiaryLinkedGameDto.CoveredPlatform> covered = new ArrayList<>();
            for (Platform platform : catalog) {
                gameSources.stream()
                        .filter(source -> isCovered(platform, SyncedOnlineHours.coveredLegacyCodes(source)))
                        .findFirst()
                        .ifPresent(source -> covered.add(
                                new DiaryLinkedGameDto.CoveredPlatform(platform.getId(), source.name())));
            }
            result.add(new DiaryLinkedGameDto(gameId, gameSources.stream().map(Enum::name).toList(), covered));
        });
        return result;
    }

    private static void addSource(Map<Long, Set<SyncedOnlineHours.Source>> sources, Long gameId, GamePlatformLink link) {
        Set<SyncedOnlineHours.Source> gameSources =
                sources.computeIfAbsent(gameId, id -> EnumSet.noneOf(SyncedOnlineHours.Source.class));
        SyncedOnlineHours.Source source = SyncedOnlineHours.sourceOf(link.getPlatform());
        if (source != null) {
            gameSources.add(source);
        }
    }

    /**
     * The line's hours go to online playtime: always for an ONLINE game; for a HYBRID one when it is sent to
     * online, or when nothing is sent and the line already counted there (counted without a run).
     */
    private static boolean goesOnline(Game owned, DiaryGameRequestDto game, DiaryEntryGame oldLine) {
        if (owned.getCategory() == GameCategory.ONLINE) {
            return true;
        }
        if (owned.getCategory() != GameCategory.HYBRID) {
            return false;
        }
        if (game.getOnline() != null) {
            return game.getOnline();
        }
        return oldLine != null && oldLine.isCountsHours() && oldLine.getExperienceId() == null;
    }

    /**
     * Online platform of a line counted into online playtime: only asked for when the game is played online
     * on two or more platforms. With a single one it is always that one, even when a stale platform the game
     * no longer has is sent back. Otherwise the sent one (must be one of them), else the one the line already
     * had; null otherwise, recording the error under {@code field} when it is required.
     */
    private Long pickOnlinePlatform(DiaryGameRequestDto game, DiaryEntryGame oldLine, Long userId, String field,
                                    Map<String, String> errors) {
        Set<Long> platformIds = onlinePlaytimeService.platformIdsOf(game.getGameId(), userId);
        if (platformIds.isEmpty()) {
            return null;
        }
        if (platformIds.size() == 1) {
            return platformIds.iterator().next();
        }
        if (game.getPlatformId() != null) {
            if (!platformIds.contains(game.getPlatformId())) {
                errors.put(field, InvalidRequestException.INVALID_PLATFORM);
            }
            return game.getPlatformId();
        }
        if (oldLine != null && oldLine.getPlatformId() != null && platformIds.contains(oldLine.getPlatformId())) {
            return oldLine.getPlatformId();
        }
        errors.put(field, InvalidRequestException.DIARY_PLATFORM_REQUIRED);
        return null;
    }

    /**
     * The sent run, else the run the line already used, else the only run being played (in progress or in its
     * postgame); null when none fits.
     */
    private static Long pickRun(DiaryGameRequestDto game, DiaryEntryGame oldLine, List<Experience> runs) {
        Set<Long> runIds = runs.stream().map(Experience::getId).collect(Collectors.toSet());
        if (game.getExperienceId() != null) {
            return runIds.contains(game.getExperienceId()) ? game.getExperienceId() : null;
        }
        if (oldLine != null && oldLine.getExperienceId() != null && runIds.contains(oldLine.getExperienceId())) {
            return oldLine.getExperienceId();
        }
        List<Experience> inProgress = runs.stream().filter(Experience::isBeingPlayed).toList();
        return inProgress.size() == 1 ? inProgress.get(0).getId() : null;
    }

    private boolean isRunOf(Long experienceId, Long gameId, Long userId) {
        return experienceRepository.findByIdAndUserId(experienceId, userId)
                .filter(run -> gameId.equals(run.getGameId()))
                .isPresent();
    }

    /**
     * Moves the game data from what {@code old} added to {@code newHours} on {@code newTarget} (null = add
     * nothing): only the difference on the same target; otherwise subtract from the old one, add to the new one.
     */
    private void moveHours(Long gameId, DiaryEntryGame old, Target newTarget, BigDecimal newHours, Long userId) {
        // An auto line's hours are in the game as much as a counted line's: the sync put them there.
        boolean inGame = old != null && (old.isCountsHours() || old.isAutoSynced());
        Target oldTarget = inGame ? new Target(old.getExperienceId(), old.getPlatformId()) : null;
        BigDecimal oldHours = oldTarget != null ? old.getHours() : BigDecimal.ZERO;

        if (Objects.equals(oldTarget, newTarget)) {
            BigDecimal delta = newHours.subtract(oldHours);
            if (newTarget != null && delta.signum() != 0) {
                addHours(newTarget, gameId, delta, userId);
            }
            return;
        }
        if (oldTarget != null) {
            addHours(oldTarget, gameId, oldHours.negate(), userId);
        }
        if (newTarget != null && newHours.signum() != 0) {
            addHours(newTarget, gameId, newHours, userId);
        }
    }

    private void addHours(Target target, Long gameId, BigDecimal delta, Long userId) {
        if (target.experienceId() != null) {
            experienceService.addHours(target.experienceId(), delta, userId);
        } else if (target.platformId() != null) {
            onlinePlaytimeService.addHours(gameId, delta, target.platformId(), userId);
        } else {
            onlinePlaytimeService.addHours(gameId, delta, userId);
        }
    }

    /** Updates the lines in place (a game keeps its row), drops the removed games and adds the new ones. */
    private static void writeLines(DiaryEntry entry, List<ResolvedGame> resolved) {
        Map<Long, DiaryEntryGame> current = new HashMap<>();
        entry.getGames().forEach(line -> current.put(line.getGameId(), line));
        Set<Long> kept = new HashSet<>();
        for (ResolvedGame game : resolved) {
            DiaryGameRequestDto request = game.request();
            DiaryEntryGame line = current.get(request.getGameId());
            if (line == null) {
                line = DiaryEntryGame.builder().entry(entry).gameId(request.getGameId()).build();
                entry.getGames().add(line);
            }
            line.setExperienceId(game.experienceId());
            line.setHours(request.getHours());
            line.setNote(trimToNull(request.getNote()));
            // An auto line keeps countsHours false: its hours came from the sync, not from the diary.
            line.setCountsHours(game.target() != null && !game.autoSynced());
            line.setPlatformId(game.target() != null && !game.autoSynced() ? game.target().platformId() : null);
            line.setAutoSynced(game.autoSynced());
            kept.add(request.getGameId());
        }
        entry.getGames().removeIf(line -> !kept.contains(line.getGameId()));
    }

    private void removeEntry(DiaryEntry entry, Long userId) {
        entry.getGames().forEach(line -> moveHours(line.getGameId(), line, null, BigDecimal.ZERO, userId));
        diaryEntryRepository.delete(entry);
    }

    private List<DiaryDayResponseDto> toResponses(List<DiaryEntry> entries, Long userId) {
        Set<Long> gameIds = new HashSet<>();
        Set<Long> runIds = new HashSet<>();
        for (DiaryEntry entry : entries) {
            for (DiaryEntryGame line : entry.getGames()) {
                gameIds.add(line.getGameId());
                if (line.getExperienceId() != null) {
                    runIds.add(line.getExperienceId());
                }
            }
        }
        Map<Long, Game> games = gameIds.isEmpty() ? Map.of() : gameRepository.findAllById(gameIds).stream()
                .filter(game -> userId.equals(game.getUserId()))
                .collect(Collectors.toMap(Game::getId, Function.identity()));
        Map<Long, String> runLabels = runIds.isEmpty() ? Map.of() : experienceRepository.findAllById(runIds).stream()
                .filter(run -> userId.equals(run.getUserId()))
                .collect(Collectors.toMap(Experience::getId, Experience::getRunLabel));
        Set<Long> synced = gameIds.isEmpty() ? Set.of() : syncedGameIds(userId);

        List<DiaryDayResponseDto> responses = new ArrayList<>();
        for (DiaryEntry entry : entries) {
            List<DiaryGameResponseDto> lines = new ArrayList<>();
            BigDecimal total = BigDecimal.ZERO;
            for (DiaryEntryGame line : entry.getGames()) {
                Game game = games.get(line.getGameId());
                lines.add(new DiaryGameResponseDto(
                        line.getGameId(),
                        game != null ? game.getName() : null,
                        game != null ? game.getCoverImageUrl() : null,
                        line.getExperienceId(),
                        line.getExperienceId() != null ? runLabels.get(line.getExperienceId()) : null,
                        line.getHours(),
                        line.getNote(),
                        line.isCountsHours(),
                        synced.contains(line.getGameId()),
                        line.isAutoSynced(),
                        line.getPlatformId()));
                total = total.add(line.getHours());
            }
            responses.add(new DiaryDayResponseDto(entry.getEntryDate(), entry.getNote(), total, lines));
        }
        return responses;
    }

    private Set<Long> syncedGameIds(Long userId) {
        Set<Long> ids = gamePlatformLinkRepository.findGameIdsByUserIdAndPlatformIn(userId, SYNCED_PLATFORMS);
        return ids == null ? Set.of() : ids;
    }

    private Game requireOwnedGame(Long gameId, Long userId) {
        return gameRepository.findByIdAndUserId(gameId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Game not found"));
    }

    private static void requireValidDate(LocalDate date) {
        if (date == null || !RunDateLimits.isWithin(date)) {
            throw new InvalidRequestException(InvalidRequestException.INVALID_DIARY_DATE);
        }
    }

    private static void requireDistinctGames(Collection<DiaryGameRequestDto> games) {
        Set<Long> seen = new HashSet<>();
        for (DiaryGameRequestDto game : games) {
            if (!seen.add(game.getGameId())) {
                throw new InvalidRequestException(InvalidRequestException.DUPLICATE_DIARY_GAME);
            }
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
