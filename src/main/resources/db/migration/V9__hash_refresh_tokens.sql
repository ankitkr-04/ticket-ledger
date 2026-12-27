-- Somebody who reads this table must not be able to log in with what it holds.
ALTER TABLE refresh_tokens RENAME COLUMN token TO token_hash;

UPDATE refresh_tokens
SET token_hash = encode(sha256(convert_to(token_hash, 'UTF8')), 'hex');

COMMENT ON COLUMN refresh_tokens.token_hash IS 'SHA-256 of the token in hex. Only the client knows the token itself.';
