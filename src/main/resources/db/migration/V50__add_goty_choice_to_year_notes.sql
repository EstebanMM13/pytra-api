-- The GOTY the user picked among the games tied on the year's best average (PUT /stats/years/{year}/goty).
-- Null: the automatic pick (more hours, then name). Deleting the game clears the choice.
ALTER TABLE year_notes ADD COLUMN goty_game_id BIGINT REFERENCES games (id) ON DELETE SET NULL;
