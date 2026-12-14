-- The all-time runs list (GET /stats/runs) pages a user's runs newest first by their start (their end when
-- they have no start), undated last, then id. This index matches that ORDER BY, so a page reads only its
-- rows instead of sorting every run of the user.
CREATE INDEX IF NOT EXISTS ix_experiences_user_played
    ON experiences (user_id, (COALESCE(start_date, end_date)) DESC NULLS LAST, id DESC);
