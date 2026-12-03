-- A DLC is a game with a base game (parent_game_id). Deleting the base game keeps its DLCs as
-- standalone games, like games keep existing when their saga is deleted.
ALTER TABLE games ADD COLUMN parent_game_id BIGINT REFERENCES games(id) ON DELETE SET NULL;

CREATE INDEX ix_games_parent_game_id ON games (parent_game_id);
