-- The platform's own account: the other side of every deposit and withdrawal.
-- DISABLED with an invalid password hash, so it can never log in.
INSERT INTO users (email, password_hash, role, status)
VALUES ('system@fincore.internal', '!', 'SYSTEM', 'DISABLED');

INSERT INTO wallets (user_id, type, currency, balance)
SELECT id, 'SYSTEM', 'INR', 0 FROM users WHERE email = 'system@fincore.internal';
