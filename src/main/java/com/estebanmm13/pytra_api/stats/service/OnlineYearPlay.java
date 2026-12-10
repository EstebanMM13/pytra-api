package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.diary.repository.OnlineDiaryYearGameHours;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * A game's counted online diary hours in one year: their total and the hours of the lines that name the
 * platform they were played on. A year's online hours go to the platforms named that year (the lines that
 * name none follow them); only a year without any named platform falls back to the playtime's split.
 */
record OnlineYearPlay(double hours, Map<Long, Double> namedPlatformHours) {

    /** The rows grouped by year (oldest first) and game. */
    static SortedMap<Integer, Map<Long, OnlineYearPlay>> byYearAndGame(List<OnlineDiaryYearGameHours> rows) {
        SortedMap<Integer, Map<Long, OnlineYearPlay>> result = new TreeMap<>();
        for (OnlineDiaryYearGameHours row : rows) {
            double hours = row.hours() != null ? row.hours().doubleValue() : 0;
            if (row.year() == null || row.gameId() == null || hours <= 0) {
                continue;
            }
            Map<Long, OnlineYearPlay> games = result.computeIfAbsent(row.year(), y -> new LinkedHashMap<>());
            OnlineYearPlay play = games.computeIfAbsent(row.gameId(), id -> new OnlineYearPlay(0, new HashMap<>()));
            if (row.platformId() != null) {
                play.namedPlatformHours().merge(row.platformId(), hours, Double::sum);
            }
            games.put(row.gameId(), new OnlineYearPlay(play.hours() + hours, play.namedPlatformHours()));
        }
        return result;
    }

    /** The named platforms' hours, only for platforms among {@code online} (a platform removed later is ignored). */
    Map<Long, Double> namedAmong(Collection<Long> online) {
        Map<Long, Double> named = new HashMap<>(namedPlatformHours);
        named.keySet().retainAll(online);
        return named;
    }

}
