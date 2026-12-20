# Concurrency and consistency lab

## Current locking strategy

Financial updates use MySQL/InnoDB transactions and `SELECT ... FOR UPDATE`. A transfer locks both account rows individually in ascending `account_id` order, rechecks account status, currency, and available funds, then writes both balances, the two ledger entries, the successful transaction state, idempotency state, and audit event in one financial transaction.

The durable request claim also locks both account rows in ascending order before inserting its `transactions` row. This short claim transaction is necessary because MySQL checks the sender and receiver foreign keys as the transaction row is inserted. Opposing transfers previously entered that insert with reversed account IDs and could deadlock while acquiring foreign-key shared locks, before the sorted financial locks were reached. The ordering is now applied before both kinds of row-locking operations. The claim commits before financial processing; account state and funds are always revalidated under locks in the financial transaction.

Idempotency claims use the database primary key on `idempotency_key`. The losing same-key request loads the winner and compares the canonical request hash: identical payloads replay the same transaction, while changed payloads receive a conflict. Test workloads confirm one transaction and one financial effect for concurrent duplicate requests.

The simulator uses a fixed `ExecutorService` of at most 16 workers, `CountDownLatch` start coordination, fresh test users/accounts per scenario, and the production `TransferService` connected to MySQL. The HTTP scorer is replaced by a deterministic LOW scorer in this database concurrency suite so these scenarios isolate InnoDB transfer/idempotency behavior; separate Spring tests cover scorer unavailability, malformed responses, timeout, retry, and high-risk review. Each account receives an `ACCOUNT_CREATED` opening snapshot before work begins. Tests reconcile with the established formula:

```text
current balance = opening snapshot
                + ledger credits - ledger debits
                + external deposits - external withdrawals
```

No opening ledger entries are created. Transfer-only workloads assert unchanged combined account value. Mixed workloads make explicit operator deposits/withdrawals, then reconcile those adjustments independently from transfer ledger entries. Cleanup deletes only rows tied to generated test accounts/users, then asserts those rows are gone and the Alice/Bob demonstration snapshots and balances remain unchanged.

## Scenarios and measurements

`ConcurrencyIntegrationTest` runs these scenarios for every configured request count:

- Many transfers from one sender.
- Competing transfers whose combined requested value exceeds the opening balance.
- Opposite-direction transfers between the same two accounts.
- Concurrent retries sharing an idempotency key and identical request.
- Concurrent reuse of one key with alternating request payloads.
- An injected failure after debit while other transfers continue.
- Transfers after explicit external deposit and withdrawal adjustments.

After every scenario, SQL checks verify nonnegative balances, account-level reconciliation, exactly one debit and one credit for every successful transaction, equal debit/credit amounts, no ledger postings for unsuccessful transactions, expected transfer-only or adjusted total balance, and one idempotency claim per persisted transaction. The run artifact records attempted requests, status counts, conflicts, replay count, exception responses, elapsed time, throughput, MySQL deadlock/lock-timeout codes 1213/1205, and opening/final balances.

Default settings run request sizes 10 and 100 twice. Larger sizes are opt-in because each request persists a claim/audit before its separate financial transaction. Example values are test configurations, not general capacity guarantees. Measurements depend on the local MySQL host, connection pool, and machine.

Risk scoring executes outside database transactions and account locks. Financial transactions reacquire and revalidate both accounts in the original ascending order after a score is accepted or a reviewer approves it. A model result or reviewer decision cannot bypass balance/status validation or alter a financial write. Phase 5C fingerprints the immutable transfer inputs and the exact feature vector for each scoring claim; a late response can only persist while its fingerprint remains current. A durable ASSESSED state can resume the local financial transaction after a process restart. Risk-service retries are bounded and only transport/timeouts/HTTP 5xx are retried; all successful financial commits still use existing transaction/idempotency guards. The Phase 4 report measures the production DB engine with a deterministic scoring stub; HTTP timeout behavior is verified separately.

## Windows PowerShell procedure

Keep `.env` local and do not print or commit it. From the repository root, load only the values the test process needs into the environment, then run either the default full Maven test suite or a selected load:

```powershell
$settingsPath = Join-Path $env:TEMP 'txnflow-maven-settings.xml'
$localEnv = @{}
Get-Content .env | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)\s*$') {
        $localEnv[$matches[1]] = $matches[2].Trim('"', "'")
    }
}
$env:MYSQL_HOST = '127.0.0.1'
$env:MYSQL_PORT = '3307'
$env:MYSQL_DATABASE = $localEnv['MYSQL_DATABASE']
$env:MYSQL_USER = $localEnv['MYSQL_USER']
$env:MYSQL_PASSWORD = $localEnv['MYSQL_PASSWORD']

Push-Location backend
mvn -s $settingsPath test
$testExitCode = $LASTEXITCODE
Pop-Location

Remove-Item Env:MYSQL_HOST, Env:MYSQL_PORT, Env:MYSQL_DATABASE, Env:MYSQL_USER, `
    Env:MYSQL_PASSWORD -ErrorAction SilentlyContinue
if ($testExitCode -ne 0) { throw "Maven tests failed with exit code $testExitCode" }
```

Run only the 500- and 1,000-request consistency workloads once each:

```powershell
$settingsPath = Join-Path $env:TEMP 'txnflow-maven-settings.xml'
$localEnv = @{}
Get-Content .env | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)\s*$') {
        $localEnv[$matches[1]] = $matches[2].Trim('"', "'")
    }
}
$env:MYSQL_HOST = '127.0.0.1'
$env:MYSQL_PORT = '3307'
$env:MYSQL_DATABASE = $localEnv['MYSQL_DATABASE']
$env:MYSQL_USER = $localEnv['MYSQL_USER']
$env:MYSQL_PASSWORD = $localEnv['MYSQL_PASSWORD']

Push-Location backend
mvn -s $settingsPath -Dtest=ConcurrencyIntegrationTest `
    '-Dtxnflow.stress.sizes=500,1000' `
    '-Dtxnflow.stress.repetitions=1' test
$testExitCode = $LASTEXITCODE
Pop-Location
Remove-Item Env:MYSQL_HOST, Env:MYSQL_PORT, Env:MYSQL_DATABASE, Env:MYSQL_USER, `
    Env:MYSQL_PASSWORD -ErrorAction SilentlyContinue
if ($testExitCode -ne 0) { throw "Concurrency integration test failed with exit code $testExitCode" }
```

Filter scenarios with `-Dtxnflow.stress.scenarios=opposite-directions,same-key-same-payload`; supported names are `same-sender`, `collectively-exceed`, `opposite-directions`, `same-key-same-payload`, `same-key-different-payload`, `injected-rollback`, and `mixed-adjustments`. The default is all scenarios. The Maven test uses the configured host mapping `127.0.0.1:3307`; it does not start, reset, or delete the Docker MySQL volume.

The test writes `backend/target/phase4-concurrency-results.md`. The checked-in report in `docs/reports/phase4-consistency-report.md` combines the actual 10/100 and 500/1,000 run artifacts; the larger sizes were run separately after the smaller matrix passed. Re-run the documented commands to refresh measurements for a different environment; do not treat local throughput as a service-level guarantee.

## Results and limits

The current measured results and tested database baseline are in [the Phase 4 consistency report](reports/phase4-consistency-report.md). The suite demonstrates the invariants for the recorded request sizes and scenarios. It does not prove the system race-free for arbitrary workloads, network failures, failover, different MySQL versions, or production traffic.

There is no deadlock retry loop in the current transfer engine. MySQL deadlocks/lock timeouts are measured and surfaced as rolled-back operations; retry behavior remains a later experiment. Optimistic version checks and isolation-level comparisons are also future experiments, not part of this implementation.
