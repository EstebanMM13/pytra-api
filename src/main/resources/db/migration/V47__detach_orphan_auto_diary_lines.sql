-- Auto diary lines (written by the platform sync) now count in the dated stats and move their hours on
-- edit or removal. Deleting a run already turns its auto lines into plain records; lines detached before
-- that left a SINGLEPLAYER game's auto line with no run, which would now read as online hours. Their hours
-- went away with the deleted run, so they become plain record-only lines, as a deletion makes them today.
UPDATE diary_entry_games deg
SET auto_synced = FALSE
FROM games g
WHERE g.id = deg.game_id
  AND deg.auto_synced = TRUE
  AND deg.experience_id IS NULL
  AND g.category = 'SINGLEPLAYER';
