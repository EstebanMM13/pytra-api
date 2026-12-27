-- Steam account verified by the OpenID callback, waiting for its user to confirm the link; NULL on the states
-- that only started the flow.
ALTER TABLE steam_link_states ADD COLUMN steam_id VARCHAR(20);
