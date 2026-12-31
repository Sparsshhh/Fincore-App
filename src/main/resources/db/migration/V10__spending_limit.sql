-- Decision 0057. The most a user wants to spend in a calendar month, set by themselves; NULL when they set none. It is
-- a reminder for the web app, not a rule: no payment is refused because of it.
ALTER TABLE wallets ADD COLUMN spending_limit DECIMAL(19,4) NULL,
    ADD CONSTRAINT ck_wallets_spending_limit CHECK (spending_limit IS NULL OR spending_limit > 0);
