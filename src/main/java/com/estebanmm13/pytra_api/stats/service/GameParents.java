package com.estebanmm13.pytra_api.stats.service;

import com.estebanmm13.pytra_api.games.model.Game;
import com.estebanmm13.pytra_api.games.repository.GameParentRow;
import com.estebanmm13.pytra_api.games.repository.GameRepository;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * DLC -> base game links of one user, built once per request. Game rankings fold a DLC into its base game:
 * its hours count for the base game and it is never listed on its own. Totals (summary hours, years, months,
 * platforms, streaks) never use this: a DLC's hours are already in them exactly once. Ratings stay each game's own.
 */
final class GameParents {

    private final Map<Long, Long> baseByDlc;

    private GameParents(Map<Long, Long> baseByDlc) {
        this.baseByDlc = baseByDlc;
    }

    /** One projection query over the user's games. */
    static GameParents of(GameRepository gameRepository, Long userId) {
        Map<Long, Long> baseByDlc = new HashMap<>();
        for (GameParentRow row : gameRepository.findParentRowsByUserId(userId)) {
            baseByDlc.put(row.gameId(), row.parentGameId());
        }
        return new GameParents(baseByDlc);
    }

    /** From already loaded games (base game fetched or proxied); links to games outside the collection are ignored. */
    static GameParents ofGames(Collection<Game> games) {
        Set<Long> ids = new HashSet<>();
        games.forEach(game -> ids.add(game.getId()));
        Map<Long, Long> baseByDlc = new HashMap<>();
        for (Game game : games) {
            if (game.getParentGame() != null && ids.contains(game.getParentGame().getId())) {
                baseByDlc.put(game.getId(), game.getParentGame().getId());
            }
        }
        return new GameParents(baseByDlc);
    }

    boolean isDlc(Long gameId) {
        return baseByDlc.containsKey(gameId);
    }

    /** The game a ranking lists these hours under: the base game for a DLC, the game itself otherwise. */
    Long rankingIdOf(Long gameId) {
        return baseByDlc.getOrDefault(gameId, gameId);
    }

    /** Hours per game with every DLC's hours added to its base game (DLCs absent); keeps first-seen order. */
    Map<Long, Double> fold(Map<Long, Double> hoursByGame) {
        Map<Long, Double> folded = new LinkedHashMap<>();
        hoursByGame.forEach((gameId, hours) -> folded.merge(rankingIdOf(gameId), hours, Double::sum));
        return folded;
    }
}
