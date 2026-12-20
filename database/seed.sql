-- Deterministic local demo identities. Re-running this seed is safe.
INSERT INTO users (name, email) VALUES
 ('Alice Example', 'alice@example.test'),
 ('Bob Example', 'bob@example.test')
ON DUPLICATE KEY UPDATE name = VALUES(name);

INSERT INTO accounts (user_id, balance, currency, status)
SELECT user_id, 10000.0000, 'INR', 'ACTIVE' FROM users
WHERE email = 'alice@example.test'
  AND NOT EXISTS (SELECT 1 FROM accounts a WHERE a.user_id = users.user_id AND a.currency = 'INR');
INSERT INTO accounts (user_id, balance, currency, status)
SELECT user_id, 2500.0000, 'INR', 'ACTIVE' FROM users
WHERE email = 'bob@example.test'
  AND NOT EXISTS (SELECT 1 FROM accounts a WHERE a.user_id = users.user_id AND a.currency = 'INR');
