-- PKCE (S256) challenge of the client that started the login; NULL for clients that send none.
ALTER TABLE exchange_code_tokens ADD COLUMN code_challenge VARCHAR(43);
