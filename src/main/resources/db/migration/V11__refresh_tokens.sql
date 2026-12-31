-- Decision 0058: staying signed in. One row per refresh token. token_hash is the SHA-256 (hex) of the token, never the
-- token itself, so this table does not let its reader sign in as anyone.
-- A token works once: used_at is set and a new row of the same family (one sign-in on one browser) takes its place.
-- Signing out, or using an old token again, deletes the whole family.
CREATE TABLE refresh_tokens (
    token_hash CHAR(64)    NOT NULL,
    family_id  CHAR(36)    NOT NULL,
    user_id    BIGINT      NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    used_at    DATETIME(6) NULL,
    PRIMARY KEY (token_hash),
    KEY idx_refresh_tokens_family (family_id),
    KEY idx_refresh_tokens_expiry (expires_at),
    CONSTRAINT fk_refresh_tokens_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB;
