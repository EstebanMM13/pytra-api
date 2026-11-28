-- Auto diary lines (written by the platform sync) now count in the dated stats and move their hours on
-- edit or removal. Two kinds of existing auto lines hold hours that are not where a run-less auto line
-- claims (the online playtime), so they become plain record-only lines, as the API makes them today:

-- 1. SINGLEPLAYER auto lines left without a run when it was deleted: their hours went away with the run.
UPDATE diary_entry_games deg
SET auto_synced = FALSE
FROM games g
WHERE g.id = deg.game_id
  AND deg.auto_synced = TRUE
  AND deg.experience_id IS NULL
  AND g.category = 'SINGLEPLAYER';

-- 2. HYBRID auto lines of a game with a run on a platform its links sync: the sync recorded the whole
--    delta, but only the rise of the online share (synced hours minus those runs) reached the online
--    playtime, so the line may hold hours the runs absorbed. Lines of HYBRID games without such a run
--    got their whole delta online and keep counting.
UPDATE diary_entry_games deg
SET auto_synced = FALSE
FROM games g
WHERE g.id = deg.game_id
  AND deg.auto_synced = TRUE
  AND deg.experience_id IS NULL
  AND g.category = 'HYBRID'
  AND EXISTS (
      SELECT 1
      FROM experiences e
      JOIN platforms p ON p.id = e.platform_id
      JOIN game_platform_links l ON l.game_id = e.game_id
      WHERE e.game_id = g.id
        AND ((l.platform = 'STEAM' AND UPPER(p.legacy_code) = 'PC')
          OR (l.platform IN ('PSN_PS4', 'PSN_PS5') AND UPPER(p.legacy_code) IN ('PS4', 'PS5'))
          OR (l.platform = 'ANDROID' AND UPPER(p.legacy_code) = 'MOBILE')));
