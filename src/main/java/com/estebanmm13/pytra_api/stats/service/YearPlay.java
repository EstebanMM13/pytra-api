package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.diary.repository.OnlineDiaryYearGameHours;
import com.estebanmm13.pytra_api.diary.repository.RunDiaryDayHours;
import com.estebanmm13.pytra_api.experiences.model.Experience;
import com.estebanmm13.pytra_api.experiences.model.ExperiencePeriod;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What a user played in one year, with the year summary's rules: a run is played in the year when it ends
 * there ({@link ExperiencePeriod#yearOf}) or has hours in it ({@link RunHours}); its hours are only the
 * year's. A game's hours in the year are its runs' plus its counted online diary hours of the year
 * (own game ids, DLCs not folded).
 */
final class YearPlay {

    private final int year;
    private final RunHours runHours;
    private final List<Experience> runs;
    private final Map<Long, Double> hoursByGame = new HashMap<>();

    private YearPlay(int year, RunHours runHours, List<Experience> runs) {
        this.year = year;
        this.runHours = runHours;
        this.runs = runs;
    }

    /**
     * @param allRuns     every run of the user
     * @param runDiary    the user's counted diary hours per run and day
     * @param onlineYears the user's counted online diary hours per year and game
     * @param today       the users' current day, the end of a run still being played
     */
    static YearPlay of(int year, Collection<Experience> allRuns, Collection<RunDiaryDayHours> runDiary,
                       Collection<OnlineDiaryYearGameHours> onlineYears, LocalDate today) {
        RunHours runHours = RunHours.of(allRuns, runDiary, today);
        List<Experience> played = allRuns.stream()
                .filter(run -> Objects.equals(ExperiencePeriod.yearOf(run), year) || runHours.playedIn(run, year))
                .toList();
        YearPlay play = new YearPlay(year, runHours, played);
        for (Experience run : played) {
            play.hoursByGame.merge(run.getGameId(), runHours.inYear(run, year), Double::sum);
        }
        for (OnlineDiaryYearGameHours row : onlineYears) {
            double hours = row.hours() != null ? row.hours().doubleValue() : 0;
            if (Objects.equals(row.year(), year) && row.gameId() != null && hours > 0) {
                play.hoursByGame.merge(row.gameId(), hours, Double::sum);
            }
        }
        return play;
    }

    int year() {
        return year;
    }

    /** The runs played in the year. */
    List<Experience> runs() {
        return runs;
    }

    /** A run's hours in the year. */
    double hoursOf(Experience run) {
        return runHours.inYear(run, year);
    }

    /** Hours per game (own id) of every game played in the year, online included; absent when not played. */
    Map<Long, Double> hoursByGame() {
        return hoursByGame;
    }
}
