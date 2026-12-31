-- Decision 0053. The dashboard adds up one wallet's credits and debits of the last 30 days. idx_ledger_wallet finds the
-- wallet but not the dates, so every entry the wallet ever had was read. This index starts at the first entry of the
-- period and holds the amount too, so the table itself is not touched.
CREATE INDEX idx_ledger_totals ON ledger_entries (wallet_id, direction, created_at, amount);
