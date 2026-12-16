package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.experiences.model.OnlinePlaytime;
import com.estebanmm13.pytra_api.platforms.mapper.PlatformMapper;
import com.estebanmm13.pytra_api.platforms.model.Platform;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.estebanmm13.pytra_api.stats.service.InsightMath.doubleOf;

/**
 * How a game's online hours (all-time or one year's) go to its online platforms, as shares of 1.
 * With the user's per-platform breakdown each platform gets its assigned part of the total and the
 * rest is unassigned; a breakdown above a total lowered later is scaled down to it. Without a
 * breakdown the hours are split evenly (the documented default).
 *
 * @param platforms the online playtime's platforms, in catalog order
 */
record OnlineSplit(List<Platform> platforms, Map<Long, Double> shares, double unassignedShare) {

    /** A game without an online playtime: its hours have no platform. */
    static final OnlineSplit NONE = new OnlineSplit(List.of(), Map.of(), 1);

    /** Hours per platform id, in catalog order, and the hours that have no platform to go to. */
    record Allocation(Map<Long, Double> platformHours, double unassigned) {
    }

    static OnlineSplit of(OnlinePlaytime playtime) {
        List<Platform> platforms = new ArrayList<>(playtime.getPlatforms());
        if (platforms.isEmpty()) {
            return NONE;
        }
        platforms.sort(PlatformMapper.CATALOG_ORDER);
        Map<Long, Double> shares = new HashMap<>();
        double assigned = platforms.stream()
                .mapToDouble(platform -> playtime.getPlatformHours().getOrDefault(platform.getId(), 0.0))
                .sum();
        double base = Math.max(doubleOf(playtime.getTotalHours()), assigned);
        if (platforms.size() < 2 || assigned <= 0) {
            platforms.forEach(platform -> shares.put(platform.getId(), 1.0 / platforms.size()));
            return new OnlineSplit(platforms, shares, 0);
        }
        platforms.forEach(platform -> shares.put(platform.getId(),
                playtime.getPlatformHours().getOrDefault(platform.getId(), 0.0) / base));
        return new OnlineSplit(platforms, shares, 1 - assigned / base);
    }

    List<Long> platformIds() {
        return platforms.stream().map(Platform::getId).toList();
    }

    /** {@code hours} by the shares; every platform is listed, even with 0 hours. No hours: nothing. */
    Allocation ofTotal(double hours) {
        Map<Long, Double> result = new LinkedHashMap<>();
        if (hours <= 0) {
            return new Allocation(result, 0);
        }
        platforms.forEach(platform -> result.put(platform.getId(), hours * shares.get(platform.getId())));
        return new Allocation(result, hours * unassignedShare);
    }

    /**
     * One year's hours: across the platforms its diary lines name that year (in proportion to their hours,
     * the lines naming none following them), or by the shares when none is named.
     */
    Allocation ofYear(OnlineYearPlay play) {
        Map<Long, Double> named = play.namedAmong(shares.keySet());
        double namedHours = named.values().stream().mapToDouble(Double::doubleValue).sum();
        if (namedHours <= 0) {
            return ofTotal(play.hours());
        }
        Map<Long, Double> result = new LinkedHashMap<>();
        for (Platform platform : platforms) {
            Double hours = named.get(platform.getId());
            if (hours != null) {
                result.put(platform.getId(), play.hours() * hours / namedHours);
            }
        }
        return new Allocation(result, 0);
    }
}
