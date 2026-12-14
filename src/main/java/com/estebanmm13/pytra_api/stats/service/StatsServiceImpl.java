package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.config.AppTimeZone;
import com.estebanmm13.pytra_api.diary.repository.DiaryEntryGameRepository;
import com.estebanmm13.pytra_api.diary.repository.OnlineDiaryYearHours;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperiencePeriod;
import com.estebanmm13.pytra_api.experiences.model.ExperienceStatus;
import com.estebanmm13.pytra_api.experiences.model.OnlinePlaytime;
import com.estebanmm13.pytra_api.experiences.model.Ratings;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceRepository;
import com.estebanmm13.pytra_api.experiences.repository.ExperienceTotals;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeRepository;
import com.estebanmm13.pytra_api.experiences.repository.OnlinePlaytimeTotals;
import com.estebanmm13.pytra_api.games.model.ReviewStatus;
import com.estebanmm13.pytra_api.games.repository.GameGenreRow;
import com.estebanmm13.pytra_api.games.repository.GameLabel;
import com.estebanmm13.pytra_api.games.repository.GameRepository;
import com.estebanmm13.pytra_api.games.repository.GameSagaRow;
import com.estebanmm13.pytra_api.games.repository.SagaRepository;
import com.estebanmm13.pytra_api.error.DuplicateResourceException;
import com.estebanmm13.pytra_api.error.InvalidRequestException;
import com.estebanmm13.pytra_api.platforms.mapper.PlatformMapper;
import com.estebanmm13.pytra_api.stats.dto.*;
import com.estebanmm13.pytra_api.stats.model.YearNote;
import com.estebanmm13.pytra_api.stats.repository.YearNoteRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Year;
import java.util.*;

@Service
// Read-only by default: the dashboard fires ~11 parallel stats requests against a 5-connection pool,
// so each request must hold one connection instead of checking one out per repository call.
@Transactional(readOnly = true)
public class StatsServiceImpl implements StatsService {

    private static final int MAX_LIMIT = 50;
    static final int MIN_YEAR = 1970;
    private static final String YEAR_NOTE_UNIQUE_CONSTRAINT = "uq_year_notes_user_year";

    private final GameRepository gameRepository;
    private final SagaRepository sagaRepository;
    private final ExperienceRepository experienceRepository;
    private final OnlinePlaytimeRepository onlinePlaytimeRepository;
    private final YearNoteRepository yearNoteRepository;
    private final DiaryEntryGameRepository diaryEntryGameRepository;
    private final YearSummaryBuilder yearSummaryBuilder;
    private final Clock clock;

    // "Today" ends the hours of the runs still being played: the users' day, not the server's (UTC).
    @Autowired
    public StatsServiceImpl(GameRepository gameRepository,
                            SagaRepository sagaRepository,
                            ExperienceRepository experienceRepository,
                            OnlinePlaytimeRepository onlinePlaytimeRepository,
                            YearNoteRepository yearNoteRepository,
                            DiaryEntryGameRepository diaryEntryGameRepository,
                            AppTimeZone appTimeZone) {
        this(gameRepository, sagaRepository, experienceRepository, onlinePlaytimeRepository, yearNoteRepository,
                diaryEntryGameRepository, appTimeZone.clock());
    }

    StatsServiceImpl(GameRepository gameRepository,
                     SagaRepository sagaRepository,
                     ExperienceRepository experienceRepository,
                     OnlinePlaytimeRepository onlinePlaytimeRepository,
                     YearNoteRepository yearNoteRepository,
                     DiaryEntryGameRepository diaryEntryGameRepository) {
        this(gameRepository, sagaRepository, experienceRepository, onlinePlaytimeRepository, yearNoteRepository,
                diaryEntryGameRepository, Clock.systemDefaultZone());
    }

    StatsServiceImpl(GameRepository gameRepository,
                     SagaRepository sagaRepository,
                     ExperienceRepository experienceRepository,
                     OnlinePlaytimeRepository onlinePlaytimeRepository,
                     YearNoteRepository yearNoteRepository,
                     DiaryEntryGameRepository diaryEntryGameRepository,
                     Clock clock) {
        this.clock = clock;
        this.gameRepository = gameRepository;
        this.sagaRepository = sagaRepository;
        this.experienceRepository = experienceRepository;
        this.onlinePlaytimeRepository = onlinePlaytimeRepository;
        this.yearNoteRepository = yearNoteRepository;
        this.diaryEntryGameRepository = diaryEntryGameRepository;
        this.yearSummaryBuilder = new YearSummaryBuilder(
                gameRepository, experienceRepository, yearNoteRepository, diaryEntryGameRepository, clock);
    }

    @Override
    public StatsSummaryDto getSummary(Long userId) {
        // One aggregate query per table instead of one query per figure.
        ExperienceTotals runs = experienceRepository.totalsByUserId(userId);
        OnlinePlaytimeTotals online = onlinePlaytimeRepository.totalsByUserId(userId);
        return new StatsSummaryDto(
                // Pending games (imported, not reviewed yet) are not in the library; DLCs count as part of their base game.
                gameRepository.countByUserIdAndReviewStatus(userId, ReviewStatus.CONFIRMED)
                        - gameRepository.countByUserIdAndReviewStatusAndParentGameIsNotNull(userId, ReviewStatus.CONFIRMED),
                sagaRepository.countByUserId(userId),
                longOf(runs.getExperienceCount()),
                doubleOf(runs.getHoursSum()),
                doubleOf(online.getHoursSum()),
                // Online playtime has no year: its flags count in these all-time totals, not in year summaries.
                longOf(runs.getPlatinumCount()) + longOf(online.getPlatinumCount()),
                longOf(runs.getFullCompletionCount()) + longOf(online.getFullCompletionCount()),
                averageRating(runs, online),
                longOf(runs.getReplayCount()),
                longOf(runs.getCompletedCount()),
                longOf(runs.getAbandonedCount()),
                longOf(runs.getTriedCount()),
                longOf(runs.getInProgressCount())
        );
    }

    /** Runs and online playtimes weigh the same: each rated one counts once. */
    private static BigDecimal averageRating(ExperienceTotals runs, OnlinePlaytimeTotals online) {
        return StatsMath.average(
                StatsMath.sum(runs.getRatingSum(), online.getRatingSum()),
                longOf(runs.getRatedCount()) + longOf(online.getRatedCount()));
    }

    static long longOf(Number value) {
        return value != null ? value.longValue() : 0L;
    }

    static double doubleOf(Number value) {
        return value != null ? value.doubleValue() : 0.0;
    }

    /**
     * Runs played per year (credits in it or hours in it; the rating uses the credits,
     * {@link ExperiencePeriod#yearOf}) plus the hours played in each year: run
     * hours spread over the days they were played ({@link RunHours}) and the online hours the diary dates. A
     * year with hours but no runs has its counts at 0 and its rating null.
     */
    @Override
    public List<YearStatDto> getByYear(Long userId) {
        List<Experience> runs = experienceRepository.findAllByUserId(userId);
        SortedMap<Integer, List<Experience>> runsByYear = experiencesByYear(runs);
        RunHours runHours = runHours(userId, runs);
        Map<Integer, Double> onlineByYear = onlineDiaryHoursByYear(userId);
        SortedSet<Integer> years = new TreeSet<>(Comparator.reverseOrder());
        years.addAll(runsByYear.keySet());
        years.addAll(runHours.years());
        years.addAll(onlineByYear.keySet());

        List<YearStatDto> result = new ArrayList<>();
        for (Integer year : years) {
            List<Experience> experiences = runsByYear.getOrDefault(year, List.of());
            double onlineHours = onlineByYear.getOrDefault(year, 0.0);
            // Runs played in the year: finished in it, or with hours in it (a postgame, a run across years).
            long played = runs.stream()
                    .filter(run -> experiences.contains(run) || runHours.playedIn(run, year))
                    .count();
            result.add(new YearStatDto(
                    year,
                    StatsMath.round2(runHours.inYear(year) + onlineHours),
                    played,
                    StatsMath.averageRating(experiences.stream().map(Experience::getRating).toList()),
                    onlineHours
            ));
        }
        return result;
    }

    @Override
    public List<Integer> getYears(Long userId) {
        SortedSet<Integer> years = new TreeSet<>(Comparator.reverseOrder());
        List<Experience> runs = experienceRepository.findAllByUserId(userId);
        years.addAll(experiencesByYear(runs).keySet());
        years.addAll(runHours(userId, runs).years());
        years.addAll(onlineDiaryHoursByYear(userId).keySet());
        return new ArrayList<>(years);
    }

    /** Diary hours counted into online playtime, per entry year (online playtime itself is undated). */
    private Map<Integer, Double> onlineDiaryHoursByYear(Long userId) {
        Map<Integer, Double> byYear = new HashMap<>();
        for (OnlineDiaryYearHours row : diaryEntryGameRepository.sumCountedOnlineHoursByYear(userId)) {
            double hours = doubleOf(row.hours());
            if (row.year() != null && hours > 0) {
                byYear.merge(row.year(), hours, Double::sum);
            }
        }
        return byYear;
    }

    @Override
    public YearSummaryDto getYearSummary(Long userId, int year) {
        return yearSummaryBuilder.build(userId, year);
    }

    @Override
    @Transactional
    public YearSummaryDto chooseGoty(Long userId, int year, Long gameId) {
        YearSummaryDto summary = yearSummaryBuilder.build(userId, year);
        boolean tied = summary.getGoty() != null && (summary.getGoty().getGameId().equals(gameId)
                || summary.getGotyTies().stream().anyMatch(game -> game.getGameId().equals(gameId)));
        if (gameId != null && !tied) {
            throw new InvalidRequestException(InvalidRequestException.INVALID_GOTY_CHOICE);
        }
        saveNote(userId, year, note -> note.setGotyGameId(gameId));
        return yearSummaryBuilder.build(userId, year);
    }

    @Override
    @Transactional
    public YearNoteDto upsertYearNote(Long userId, int year, YearNoteRequestDto request) {
        requireValidYear(year);
        return toNoteDto(saveNote(userId, year, note -> {
            note.setSummary(blankToNull(request.getSummary()));
            note.setHighlights(blankToNull(request.getHighlights()));
        }));
    }

    /** Creates or updates the year's note row (texts and GOTY pick share it); a concurrent first save is a 409. */
    private YearNote saveNote(Long userId, int year, java.util.function.Consumer<YearNote> change) {
        YearNote note = yearNoteRepository.findByUserIdAndYear(userId, year)
                .orElseGet(() -> YearNote.builder().userId(userId).year(year).build());
        change.accept(note);
        try {
            // Flush now so two concurrent first saves surface as 409 instead of a 500 at commit.
            return yearNoteRepository.saveAndFlush(note);
        } catch (DataIntegrityViolationException e) {
            // Only the (user_id, year) race is a conflict; any other integrity error is a real bug.
            if (violates(e, YEAR_NOTE_UNIQUE_CONSTRAINT)) {
                throw new DuplicateResourceException("Year note was saved concurrently, retry");
            }
            throw e;
        }
    }

    private static boolean violates(DataIntegrityViolationException e, String constraintName) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation
                    && constraintName.equalsIgnoreCase(violation.getConstraintName())) {
                return true;
            }
            if (cause.getMessage() != null && cause.getMessage().contains(constraintName)) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }

    /** Years accepted by the year endpoints: 1970 to next year. */
    static void requireValidYear(int year) {
        if (year < MIN_YEAR || year > Year.now().getValue() + 1) {
            throw new InvalidRequestException(InvalidRequestException.INVALID_YEAR);
        }
    }

    static YearNoteDto toNoteDto(YearNote note) {
        return new YearNoteDto(note.getSummary(), note.getHighlights(), note.getUpdatedAt());
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }

    @Override
    public List<InProgressExperienceDto> getInProgress(Long userId) {
        Map<Long, GameLabel> games = gamesById(userId);

        // In progress, plus completed runs whose postgame is still being played.
        List<Experience> experiences = new ArrayList<>(experienceRepository
                .findAllByUserIdAndStatusIn(userId, List.of(ExperienceStatus.EN_CURSO, ExperienceStatus.COMPLETADO))
                .stream().filter(Experience::isBeingPlayed).toList());
        // Most recently started first; undated runs last, most recently edited first.
        experiences.sort(Comparator
                .comparing(Experience::getStartDate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Experience::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Experience::getId, Comparator.reverseOrder()));

        List<InProgressExperienceDto> result = new ArrayList<>();
        for (Experience experience : experiences) {
            GameLabel game = games.get(experience.getGameId());
            result.add(new InProgressExperienceDto(
                    experience.getId(),
                    experience.getGameId(),
                    game != null ? game.name() : "Unknown",
                    game != null ? game.coverImageUrl() : null,
                    experience.getRunLabel(),
                    PlatformMapper.legacyCodeOf(experience.getPlatform()),
                    PlatformMapper.idOf(experience.getPlatform()),
                    PlatformMapper.nameOf(experience.getPlatform()),
                    PlatformMapper.colorOf(experience.getPlatform()),
                    experience.getStartDate(),
                    hoursOf(experience),
                    experience.getUpdatedAt(),
                    experience.getStatus() == ExperienceStatus.COMPLETADO
            ));
        }
        return result;
    }

    @Override
    public List<SagaStatDto> getBySaga(Long userId, Integer year) {
        // Projection rows (game id + saga), in game id order: no entities nor genres are loaded.
        List<GameSagaRow> games = gameRepository.findSagaRowsByUserIdAndReviewStatus(userId, ReviewStatus.CONFIRMED);
        GameParents parents = GameParents.of(gameRepository, userId);
        Map<Long, Double> hoursByGameId = hoursByGameId(userId, parents, year);

        // A DLC is part of its base game: counted once, under the base game's saga, with the DLC hours.
        Map<Long, Accumulator> bySaga = new LinkedHashMap<>();
        for (GameSagaRow game : games) {
            if (parents.isDlc(game.gameId())) continue;
            // A year counts only the games played in it.
            if (year != null && !hoursByGameId.containsKey(game.gameId())) continue;
            Long sagaId = game.sagaId();
            String sagaName = sagaId != null ? game.sagaName() : "Sin saga";
            Accumulator acc = bySaga.computeIfAbsent(sagaId, id -> new Accumulator(sagaName));
            acc.count++;
            acc.hours += hoursByGameId.getOrDefault(game.gameId(), 0.0);
        }

        List<SagaStatDto> result = new ArrayList<>();
        for (Map.Entry<Long, Accumulator> entry : bySaga.entrySet()) {
            Accumulator acc = entry.getValue();
            result.add(new SagaStatDto(entry.getKey(), acc.name, acc.count, acc.hours));
        }
        result.sort((a, b) -> Double.compare(b.getTotalHours(), a.getTotalHours()));
        return result;
    }

    @Override
    public List<GenreStatDto> getByGenre(Long userId, Integer year) {
        // One projection row per (game, genre) pair, in game id order: no entities are loaded.
        List<GameGenreRow> gameGenres = gameRepository.findGenreRowsByUserIdAndReviewStatus(userId, ReviewStatus.CONFIRMED);
        GameParents parents = GameParents.of(gameRepository, userId);
        Map<Long, Double> hoursByGameId = hoursByGameId(userId, parents, year);

        // A DLC is part of its base game: counted once, under the base game's genres, with the DLC hours.
        Map<Long, Accumulator> byGenre = new LinkedHashMap<>();
        for (GameGenreRow gameGenre : gameGenres) {
            if (parents.isDlc(gameGenre.gameId())) continue;
            if (year != null && !hoursByGameId.containsKey(gameGenre.gameId())) continue;
            Accumulator acc = byGenre.computeIfAbsent(gameGenre.genreId(), id -> new Accumulator(gameGenre.genreName()));
            acc.count++;
            acc.hours += hoursByGameId.getOrDefault(gameGenre.gameId(), 0.0);
        }

        List<GenreStatDto> result = new ArrayList<>();
        for (Map.Entry<Long, Accumulator> entry : byGenre.entrySet()) {
            Accumulator acc = entry.getValue();
            result.add(new GenreStatDto(entry.getKey(), acc.name, acc.count, acc.hours));
        }
        result.sort((a, b) -> Double.compare(b.getTotalHours(), a.getTotalHours()));
        return result;
    }

    @Override
    public List<TopRatedExperienceDto> getTopRated(Long userId, int limit) {
        Map<Long, String> gameNames = gameNamesById(userId);

        List<TopRatedExperienceDto> result = new ArrayList<>();
        for (Experience experience : experienceRepository.findAllByUserIdAndRatingIsNotNullOrderByRatingDesc(userId)) {
            result.add(new TopRatedExperienceDto(
                    experience.getGameId(),
                    gameNames.getOrDefault(experience.getGameId(), "Unknown"),
                    experience.getRunLabel(),
                    Ratings.normalize(experience.getRating()),
                    experience.getId(),
                    false
            ));
        }
        for (OnlinePlaytime onlinePlaytime : onlinePlaytimeRepository.findAllByUserIdAndGeneralRatingIsNotNull(userId)) {
            result.add(new TopRatedExperienceDto(
                    onlinePlaytime.getGameId(),
                    gameNames.getOrDefault(onlinePlaytime.getGameId(), "Unknown"),
                    null,
                    Ratings.normalize(onlinePlaytime.getGeneralRating()),
                    null,
                    true
            ));
        }
        // Stable sort: on equal ratings runs keep their repository order and come before online entries.
        result.sort(Comparator.comparing(TopRatedExperienceDto::getRating, Comparator.reverseOrder()));
        return result.stream().limit(clampLimit(limit)).toList();
    }

    @Override
    public List<MostPlayedGameDto> getMostPlayedSingleplayer(Long userId, int limit) {
        Map<Long, String> gameNames = gameNamesById(userId);

        // A DLC's run hours count for its base game; the DLC is not listed on its own.
        Map<Long, Double> hoursByGame = new LinkedHashMap<>();
        for (Object[] row : experienceRepository.sumHoursGroupedByGameId(userId)) {
            hoursByGame.merge((Long) row[0], (Double) row[1], Double::sum);
        }
        List<MostPlayedGameDto> result = new ArrayList<>();
        GameParents.of(gameRepository, userId).fold(hoursByGame).forEach((gameId, hours) ->
                result.add(new MostPlayedGameDto(gameId, gameNames.getOrDefault(gameId, "Unknown"), hours)));
        result.sort((a, b) -> Double.compare(b.getTotalHours(), a.getTotalHours()));
        return result.stream().limit(clampLimit(limit)).toList();
    }

    @Override
    public List<MostPlayedGameDto> getMostPlayedOnline(Long userId, int limit) {
        Map<Long, String> gameNames = gameNamesById(userId);

        // A DLC's online hours count for its base game; the DLC is not listed on its own.
        Map<Long, Double> hoursByGame = new LinkedHashMap<>();
        for (OnlinePlaytime onlinePlaytime : onlinePlaytimeRepository.findAllByUserIdOrderByTotalHoursDesc(userId)) {
            hoursByGame.merge(onlinePlaytime.getGameId(),
                    onlinePlaytime.getTotalHours() != null ? onlinePlaytime.getTotalHours() : 0.0, Double::sum);
        }
        List<MostPlayedGameDto> result = new ArrayList<>();
        GameParents.of(gameRepository, userId).fold(hoursByGame).forEach((gameId, hours) ->
                result.add(new MostPlayedGameDto(gameId, gameNames.getOrDefault(gameId, "Unknown"), hours)));
        // Stable: without DLCs the repository order (most hours first) is kept as it was.
        result.sort((a, b) -> Double.compare(b.getTotalHours(), a.getTotalHours()));
        return result.stream().limit(clampLimit(limit)).toList();
    }

    /**
     * Hours per game with DLC hours in their base game: all time (run plus online hours, the library's
     * totalHours), or only the games played in {@code year} with that year's hours (see {@link YearPlay}).
     */
    private Map<Long, Double> hoursByGameId(Long userId, GameParents parents, Integer year) {
        if (year != null) {
            requireValidYear(year);
            YearPlay play = YearPlay.of(year, experienceRepository.findAllByUserId(userId),
                    diaryEntryGameRepository.sumCountedRunHoursByDay(userId),
                    diaryEntryGameRepository.sumCountedOnlineHoursByYearAndGame(userId), LocalDate.now(clock));
            return parents.fold(play.hoursByGame());
        }
        Map<Long, Double> map = new HashMap<>();
        for (Object[] row : experienceRepository.sumHoursGroupedByGameId(userId)) {
            map.merge((Long) row[0], (Double) row[1], Double::sum);
        }
        for (Object[] row : onlinePlaytimeRepository.sumTotalHoursGroupedByGameId(userId)) {
            map.merge((Long) row[0], (Double) row[1], Double::sum);
        }
        return parents.fold(map);
    }

    /** Experiences grouped by {@link ExperiencePeriod#yearOf}, newest year first; undated ones are dropped. */
    private static SortedMap<Integer, List<Experience>> experiencesByYear(List<Experience> runs) {
        SortedMap<Integer, List<Experience>> byYear = new TreeMap<>(Comparator.reverseOrder());
        for (Experience experience : runs) {
            Integer year = ExperiencePeriod.yearOf(experience);
            if (year != null) {
                byYear.computeIfAbsent(year, y -> new ArrayList<>()).add(experience);
            }
        }
        return byYear;
    }

    private RunHours runHours(Long userId, List<Experience> runs) {
        return RunHours.of(runs, diaryEntryGameRepository.sumCountedRunHoursByDay(userId), LocalDate.now(clock));
    }

    static double sumHours(List<Experience> experiences) {
        double total = 0;
        for (Experience experience : experiences) {
            total += hoursOf(experience);
        }
        return total;
    }

    static double hoursOf(Experience experience) {
        return experience.getHours() != null ? experience.getHours() : 0.0;
    }

    private Map<Long, GameLabel> gamesById(Long userId) {
        Map<Long, GameLabel> map = new HashMap<>();
        for (GameLabel game : gameRepository.findLabelsByUserId(userId)) {
            map.put(game.id(), game);
        }
        return map;
    }

    private Map<Long, String> gameNamesById(Long userId) {
        Map<Long, String> map = new HashMap<>();
        for (GameLabel game : gameRepository.findLabelsByUserId(userId)) {
            map.put(game.id(), game.name());
        }
        return map;
    }

    private int clampLimit(int limit) {
        return Math.min(Math.max(limit, 1), MAX_LIMIT);
    }

    static class Accumulator {
        final String name;
        long count;
        double hours;

        Accumulator(String name) {
            this.name = name;
        }
    }
}
