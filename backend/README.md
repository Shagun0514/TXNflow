# TxnFlow backend

Java 21, Spring Boot 4.0.9, Spring Web MVC, Spring JDBC, Bean Validation, Spring Security OAuth2 Client, MySQL Connector/J, and focused Boot test starters. The backend includes account/user APIs, operator adjustments, idempotent atomic transfers, ledger/audit, concurrency harness, and controlled risk scoring integration.

## Database configuration

The default JDBC host is `mysql` and port is `3306`, for a future backend container on the same Compose network. From Windows, set `MYSQL_HOST=127.0.0.1` and `MYSQL_PORT=3307` to connect through the current Compose port mapping. `MYSQL_DATABASE` defaults to `txnflow`, `MYSQL_USER` to `txnflow_app`, and `MYSQL_PASSWORD` must be supplied through the environment. The application does not print datasource credentials.

Transfers require an `Idempotency-Key` header. Deposit/withdraw and risk-review endpoints require the trusted `txnflow-operator` authority from the Keycloak realm role claim described below. No operator token header is accepted.

PowerShell local run (loads the existing root `.env` into process environment without printing values):

```powershell
$envValues = @{}
Get-Content ..\.env | ForEach-Object {
  if ($_ -match '^\s*([^#=]+)=(.*)\s*$') { $envValues[$matches[1]] = $matches[2] }
}
$env:MYSQL_HOST = '127.0.0.1'
$env:MYSQL_PORT = '3307'
$env:MYSQL_DATABASE = 'txnflow'
$env:MYSQL_USER = 'txnflow_app'
$env:MYSQL_PASSWORD = $envValues['MYSQL_PASSWORD']
.\mvnw.cmd spring-boot:run
Remove-Item Env:\MYSQL_PASSWORD
```

Endpoints: `GET /api/health`, user create/read, account create/read, `POST /api/transactions/transfer`, `GET /api/transactions/{id}`, operator-protected account deposit/withdraw, and operator-protected risk review list/decision/history/metrics at `/api/risk/reviews`. Risk-review decision requests carry only a decision and optional note; reviewer and audit actor IDs come from the authenticated mapped principal. Approval calls the same Java financial transfer path and revalidates accounts and funds under sorted locks. New accounts start at zero and receive a zero opening-balance snapshot. Health checks database connectivity and required application tables, columns, and risk-status constraints, and reports separate database/schema readiness. Fresh Compose initialization applies schema, indexes, seed data, V002, then V004–V006; V003 is already included in `schema.sql`. Existing volumes are not initialized by Compose scripts and require only migrations missing from that database. Risk-gated transfers use `TXNFLOW_RISK_URL` (default `http://localhost:8000` locally, Compose sets `http://risk-service:8000`), 500 ms connect and 2 s response timeouts, and configurable thresholds. See [the API and transaction contract](../docs/risk-api-contract.md).

Integration tests create isolated throwaway users/accounts, clean up those rows, and never mutate Alice or Bob. They cover successful transfers, rollback/failure, invalid amounts, account state, idempotency, ledger reconciliation, operator adjustments, risk unavailability/retry, malformed responses, high-risk review hold, scorer timeout, API health, and database connectivity. The deterministic DB concurrency suite substitutes only the HTTP boundary; it continues to exercise the real MySQL transaction service.

## Local Keycloak BFF login (development only)

For the reproducible disposable setup and live-flow checklist, use [the isolated local Keycloak guide](../docs/keycloak-local.md). It uses a dedicated Compose project and tmpfs storage, not the existing Keycloak or the root Compose database. The legacy manual configuration below describes the previously used local instance and remains configurable through the environment variables listed here.

The backend uses Spring Security OAuth2 Login with a server-side session and authorization-code PKCE (S256). `GET /api/health` is public; other routes require an authenticated session. Anonymous `/api/**` calls return 401. `POST /logout` requires a CSRF token, invalidates the local session, and initiates Keycloak logout. Login resolves only an exact `(issuer, subject)` mapping; email is never used to find or link a TxnFlow user. Customer account, user, transfer-sender, and transaction reads are ownership-scoped. Deposit, withdrawal, and risk-review endpoints require the trusted `txnflow-operator` ID-token role claim; reviewer and audit actor IDs come from the mapped principal. Do not expose this simulator outside local development.

### Backend environment variables

The root `.env` is the local source for both Compose and the host-run development backend. `.env` and `.env.*` are ignored by Git; `.env.example` contains nonsecret defaults only. The issuer, client ID, callback, logout return URL, local cookie setting, and Vite proxy target are configured in `.env` for this setup. The client secret and provisioning token are separate server-side values:

| Variable | Local value / purpose |
|---|---|
| `TXNFLOW_OIDC_ISSUER_URI` | `http://127.0.0.1:8081/realms/txnflow-local` |
| `TXNFLOW_OIDC_CLIENT_ID` | `txnflow-bff` |
| `TXNFLOW_OIDC_CLIENT_SECRET` | Enter the secret generated for this Keycloak confidential client. It is currently blank in `.env`; do not put it in source code or a `VITE_` variable. |
| `TXNFLOW_OIDC_REDIRECT_URI` | `http://127.0.0.1:5173/login/oauth2/code/keycloak` |
| `TXNFLOW_OIDC_POST_LOGOUT_REDIRECT_URI` | `http://127.0.0.1:5173/` |
| `TXNFLOW_IDENTITY_PROVISIONING_TOKEN` | Separate optional secret used only for protected identity provisioning. It is currently blank; set a locally generated value only when provisioning is authorized. Never reuse the Keycloak client secret. |
| `TXNFLOW_SESSION_COOKIE_SECURE` | `false` for this local HTTP setup; set `true` when backend traffic uses HTTPS. |
| `VITE_PROXY_TARGET` | `http://127.0.0.1:8080`; Vite proxies `/api`, `/oauth2`, `/login`, and `/logout` to the host backend. This is a URL, not a secret. |
| `MYSQL_HOST`, `MYSQL_PORT`, `MYSQL_DATABASE`, `MYSQL_USER`, `MYSQL_PASSWORD` | Existing local MySQL settings. For host-run backend use `127.0.0.1`, `3307`, `txnflow`, and the credentials already in `.env`. |
| `SERVER_PORT`, `SERVER_ADDRESS` | Optional; defaults are `8080` and `127.0.0.1`. |
| `TXNFLOW_RISK_URL`, `TXNFLOW_RISK_CONNECT_TIMEOUT`, `TXNFLOW_RISK_READ_TIMEOUT` | Optional risk scorer configuration; local defaults are documented in the API contract. |

The existing root `.env` does not yet contain `TXNFLOW_OIDC_CLIENT_SECRET`; enter the value from Keycloak under that exact key in `.env`. Leave `TXNFLOW_IDENTITY_PROVISIONING_TOKEN` empty unless using its separate protected flow. Do not share `.env` contents in logs or messages.

### Keycloak requirements

In realm `txnflow-local`, configure the OpenID Connect client `txnflow-bff` as follows:

- Enable client authentication and Standard Flow. Disable Implicit Flow and Direct Access Grants.
- Set client authentication to `Client ID and Secret`; copy the generated client secret to `TXNFLOW_OIDC_CLIENT_SECRET` in the root `.env`.
- Require PKCE method S256.
- Register Valid Redirect URI `http://127.0.0.1:5173/login/oauth2/code/keycloak`, Web Origin `http://127.0.0.1:5173`, and Valid post logout redirect URI `http://127.0.0.1:5173/`.
- Configure the realm `roles` client scope mapper to include realm roles in the signed ID token at `realm_access.roles` (JSON array of strings).
- Assign realm role `txnflow-operator` only to authorized operator users. The ordinary `txnflow-user` remains without this role.

The backend trusts only `realm_access.roles` from the issuer-validated ID token. Other role claim paths, user-info values, request bodies, and headers cannot grant operator access. Missing role claims mean ordinary customer access; malformed claims fail login.

### Start backend and frontend locally

Start MySQL using the existing Compose service if it is not already running (`docker compose up -d mysql`). This uses the existing `mysql_data` volume; do not remove volumes. In one PowerShell window, from the repository root, load the ignored `.env` into the current process and run the backend. This does not print values:

```powershell
Set-Location C:\Users\shagun\TxnFlow
$localEnv = @{}
Get-Content .env | ForEach-Object {
  if (# TxnFlow backend

Java 21, Spring Boot 4.0.9, Spring Web MVC, Spring JDBC, Bean Validation, Spring Security OAuth2 Client, MySQL Connector/J, and focused Boot test starters. The backend includes account/user APIs, operator adjustments, idempotent atomic transfers, ledger/audit, concurrency harness, and controlled risk scoring integration.

## Database configuration

The default JDBC host is `mysql` and port is `3306`, for a future backend container on the same Compose network. From Windows, set `MYSQL_HOST=127.0.0.1` and `MYSQL_PORT=3307` to connect through the current Compose port mapping. `MYSQL_DATABASE` defaults to `txnflow`, `MYSQL_USER` to `txnflow_app`, and `MYSQL_PASSWORD` must be supplied through the environment. The application does not print datasource credentials.

Transfers require an `Idempotency-Key` header. Deposit/withdraw and risk-review endpoints require the trusted `txnflow-operator` authority from the Keycloak realm role claim described below. No operator token header is accepted.

PowerShell local run (loads the existing root `.env` into process environment without printing values):

```powershell
$envValues = @{}
Get-Content ..\.env | ForEach-Object {
  if ($_ -match '^\s*([^#=]+)=(.*)\s*$') { $envValues[$matches[1]] = $matches[2] }
}
$env:MYSQL_HOST = '127.0.0.1'
$env:MYSQL_PORT = '3307'
$env:MYSQL_DATABASE = 'txnflow'
$env:MYSQL_USER = 'txnflow_app'
$env:MYSQL_PASSWORD = $envValues['MYSQL_PASSWORD']
.\mvnw.cmd spring-boot:run
Remove-Item Env:\MYSQL_PASSWORD
```

Endpoints: `GET /api/health`, user create/read, account create/read, `POST /api/transactions/transfer`, `GET /api/transactions/{id}`, operator-protected account deposit/withdraw, and operator-protected risk review list/decision/history/metrics at `/api/risk/reviews`. Risk-review decision requests carry only a decision and optional note; reviewer and audit actor IDs come from the authenticated mapped principal. Approval calls the same Java financial transfer path and revalidates accounts and funds under sorted locks. New accounts start at zero and receive a zero opening-balance snapshot. Health checks database connectivity and required application tables, columns, and risk-status constraints, and reports separate database/schema readiness. Fresh Compose initialization applies schema, indexes, seed data, V002, then V004–V006; V003 is already included in `schema.sql`. Existing volumes are not initialized by Compose scripts and require only migrations missing from that database. Risk-gated transfers use `TXNFLOW_RISK_URL` (default `http://localhost:8000` locally, Compose sets `http://risk-service:8000`), 500 ms connect and 2 s response timeouts, and configurable thresholds. See [the API and transaction contract](../docs/risk-api-contract.md).

Integration tests create isolated throwaway users/accounts, clean up those rows, and never mutate Alice or Bob. They cover successful transfers, rollback/failure, invalid amounts, account state, idempotency, ledger reconciliation, operator adjustments, risk unavailability/retry, malformed responses, high-risk review hold, scorer timeout, API health, and database connectivity. The deterministic DB concurrency suite substitutes only the HTTP boundary; it continues to exercise the real MySQL transaction service.

## Local Keycloak BFF login (development only)

The backend uses Spring Security OAuth2 Login with a server-side session and authorization-code PKCE (S256). `GET /api/health` is public; other routes require an authenticated session. Anonymous `/api/**` calls return 401. `POST /logout` requires a CSRF token, invalidates the local session, and initiates Keycloak logout. Login resolves only an exact `(issuer, subject)` mapping; email is never used to find or link a TxnFlow user. Customer account, user, transfer-sender, and transaction reads are ownership-scoped. Deposit, withdrawal, and risk-review endpoints require the trusted `txnflow-operator` ID-token role claim; reviewer and audit actor identities come from the mapped principal. Do not expose this simulator outside local development.

Run a local Keycloak container separately from the existing MySQL Compose service. Use a distinct Keycloak volume; never remove the existing `mysql_data` volume:

```powershell
docker volume create txnflow_keycloak_data
docker run --name txnflow-keycloak -p 127.0.0.1:8081:8080 `
  -v txnflow_keycloak_data:/opt/keycloak/data `
  -e KC_BOOTSTRAP_ADMIN_USERNAME=<local-admin> `
  -e KC_BOOTSTRAP_ADMIN_PASSWORD=<local-only-password> `
  quay.io/keycloak/keycloak:<pinned-version> start-dev
```

In the local Keycloak admin console, create realm `txnflow-local` and an OpenID Connect client `txnflow-bff`. Enable client authentication and Standard Flow; disable Implicit Flow and Direct Access Grants. Require PKCE method S256. Register these exact local URLs:

- Redirect URI: `http://127.0.0.1:5173/login/oauth2/code/keycloak`
- Web origin: `http://127.0.0.1:5173`
- Post-logout redirect URI: `http://127.0.0.1:5173/`

Create a realm role named exactly `txnflow-operator` and assign it only to authorized operators. Configure the Keycloak `roles` client scope's realm-role mapper to include the role in the signed ID token at `realm_access.roles` (JSON array of strings). The backend trusts only that exact claim path from the already issuer-validated ID token; `roles`, client `resource_access`, user-info values, request bodies, and headers cannot grant operator access. Users with a missing role claim remain ordinary customers; malformed `realm_access.roles` claims fail login.

Keep the client secret only in the backend process environment. For a host-run backend, set `TXNFLOW_OIDC_ISSUER_URI` to `http://127.0.0.1:8081/realms/txnflow-local`, `TXNFLOW_OIDC_CLIENT_ID` to the client ID, `TXNFLOW_OIDC_CLIENT_SECRET` to the Keycloak-generated secret, and `TXNFLOW_OIDC_REDIRECT_URI` to the registered redirect above. Set `TXNFLOW_OIDC_POST_LOGOUT_REDIRECT_URI` to the registered post-logout URL. Do not use any `VITE_` variable for credentials. The HTTP local default uses `TXNFLOW_SESSION_COOKIE_SECURE=false`; set it to `true` whenever serving the backend over HTTPS. Session cookies are HttpOnly and SameSite=Lax with a 30-minute idle timeout.

Run the backend on the host at `127.0.0.1:8080` and Vite on `127.0.0.1:5173`. Vite proxies `/api`, `/oauth2`, `/login`, and `/logout` to the backend; navigate to `/oauth2/authorization/keycloak` to start login. No frontend login UI is included yet. The existing Compose backend binds inside its container but remains published only on host loopback; live Keycloak login is documented for the host-run backend and has not been integration-tested against a running Keycloak instance.

### Explicit identity provisioning

Apply additive migrations V005 and V006 after V004 using the established database migration procedure. V005 creates only `user_identities`, with a foreign key to `users` and a unique, case-sensitive issuer/subject pair. V006 adds nullable `actor_user_id` foreign keys to audit, balance-adjustment, and review-history rows. Existing historical rows remain null and unchanged. Login will remain denied until V005 is applied and an identity is explicitly mapped.

No seeded identity is created. For the initial account bootstrap, an authorized database administrator must verify the intended existing `user_id` and the OIDC `iss` and `sub` claims from a trusted source, then explicitly insert that mapping:

```sql
INSERT INTO user_identities (user_id, issuer, subject)
VALUES (<verified_user_id>, 'http://127.0.0.1:8081/realms/txnflow-local', '<verified_oidc_sub>');
```

After a mapped user can authenticate, additional mappings can be provisioned through `POST /api/provisioning/identity-mappings`. The endpoint requires the authenticated BFF session, CSRF token, and a separate server-side `TXNFLOW_IDENTITY_PROVISIONING_TOKEN`; requests must name the configured issuer and an explicit existing `userId` and `subject`. Leave this token unset except during authorized local provisioning. Never derive the mapping from email. A duplicate issuer/subject is rejected by the unique constraint.

## Windows-hosted Maven tests

The application defaults to `mysql:3306` for Compose. For tests run from Windows PowerShell, load the authorized local DB settings from the root `.env` and override only the host mapping to `127.0.0.1:3307`. The command below uses the repository-local Maven cache settings file; it does not print credentials or change production/Compose configuration.

```powershell
Set-Location C:\Users\shagun\TxnFlow
$localEnv = @{}
Get-Content .env | ForEach-Object {
  if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)\s*$') {
    $localEnv[$matches[1]] = $matches[2].Trim('"', "'")
  }
}
if ($localEnv['MYSQL_DATABASE'] -ne 'txnflow') { throw 'Expected MYSQL_DATABASE=txnflow' }
$env:MYSQL_HOST = '127.0.0.1'
$env:MYSQL_PORT = '3307'
$env:MYSQL_DATABASE = $localEnv['MYSQL_DATABASE']
$env:MYSQL_USER = $localEnv['MYSQL_USER']
$env:MYSQL_PASSWORD = $localEnv['MYSQL_PASSWORD']
try {
  mvn -s backend/target/isolated-settings.xml -f backend/pom.xml test
  $testExitCode = $LASTEXITCODE
} finally {
  Remove-Item Env:MYSQL_HOST, Env:MYSQL_PORT, Env:MYSQL_DATABASE, Env:MYSQL_USER, `
    Env:MYSQL_PASSWORD -ErrorAction SilentlyContinue
}
if ($testExitCode -ne 0) { throw "Maven tests failed with exit code $testExitCode" }
```

Phase 5C adds `database/migrations/V004__phase5c_review_retry_observability.sql`. V004 was previously applied and verified against the existing `txnflow` database; it adds risk-claim metadata, review history, attempt observations, and a queue index without resetting tables or modifying balances. The prior Phase 5C run passed the full Maven suite (22/22) and verified test cleanup and reconciliation; see `docs/implementation-roadmap.md`. A later readiness audit could not reconnect to MySQL at `127.0.0.1:3307`, so that audit did not rerun database-backed tests or independently recheck current balances. Apply V004 only on databases where it is not already applied, after V003, using the established migration procedure.
 -match '^\s*([^#=\s]+)\s*=\s*(.*)\s*## Windows-hosted Maven tests

The application defaults to `mysql:3306` for Compose. For tests run from Windows PowerShell, load the authorized local DB settings from the root `.env` and override only the host mapping to `127.0.0.1:3307`. The command below uses the repository-local Maven cache settings file; it does not print credentials or change production/Compose configuration.

```powershell
Set-Location C:\Users\shagun\TxnFlow
$localEnv = @{}
Get-Content .env | ForEach-Object {
  if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)\s*$') {
    $localEnv[$matches[1]] = $matches[2].Trim('"', "'")
  }
}
if ($localEnv['MYSQL_DATABASE'] -ne 'txnflow') { throw 'Expected MYSQL_DATABASE=txnflow' }
$env:MYSQL_HOST = '127.0.0.1'
$env:MYSQL_PORT = '3307'
$env:MYSQL_DATABASE = $localEnv['MYSQL_DATABASE']
$env:MYSQL_USER = $localEnv['MYSQL_USER']
$env:MYSQL_PASSWORD = $localEnv['MYSQL_PASSWORD']
try {
  mvn -s backend/target/isolated-settings.xml -f backend/pom.xml test
  $testExitCode = $LASTEXITCODE
} finally {
  Remove-Item Env:MYSQL_HOST, Env:MYSQL_PORT, Env:MYSQL_DATABASE, Env:MYSQL_USER, `
    Env:MYSQL_PASSWORD -ErrorAction SilentlyContinue
}
if ($testExitCode -ne 0) { throw "Maven tests failed with exit code $testExitCode" }
```

Phase 5C adds `database/migrations/V004__phase5c_review_retry_observability.sql`. V004 was previously applied and verified against the existing `txnflow` database; it adds risk-claim metadata, review history, attempt observations, and a queue index without resetting tables or modifying balances. The prior Phase 5C run passed the full Maven suite (22/22) and verified test cleanup and reconciliation; see `docs/implementation-roadmap.md`. A later readiness audit could not reconnect to MySQL at `127.0.0.1:3307`, so that audit did not rerun database-backed tests or independently recheck current balances. Apply V004 only on databases where it is not already applied, after V003, using the established migration procedure.
) {
    $localEnv[$matches[1]] = $matches[2].Trim('"', "'")
  }
}
foreach ($name in $localEnv.Keys) { [Environment]::SetEnvironmentVariable($name, $localEnv[$name], 'Process') }
$env:MYSQL_HOST = '127.0.0.1'
$env:MYSQL_PORT = '3307'
$env:SERVER_ADDRESS = '127.0.0.1'
.\backend\mvnw.cmd -f backend\pom.xml spring-boot:run
```

Keep that process window open. In a second PowerShell window, start Vite:

```powershell
Set-Location C:\Users\shagun\TxnFlow\frontend
npm run dev -- --host 127.0.0.1
```

Open `http://127.0.0.1:5173/oauth2/authorization/keycloak` to start login. Vite forwards the browser callback to the backend. The backend listens at `http://127.0.0.1:8080`; no frontend login UI is included yet. The Compose backend is separate and is not the host-run OIDC configuration described here.

### Identity mapping and protected provisioning

Apply additive migrations V005 and V006 after V004 using the established migration procedure. V005 creates only `user_identities`, with a foreign key to `users` and a unique, case-sensitive issuer/subject pair. V006 adds nullable `actor_user_id` foreign keys to audit, balance-adjustment, and review-history rows. Existing historical rows remain null and unchanged. Login remains denied until V005 is applied and an identity is explicitly mapped.

No seeded identity is created. For initial bootstrap, an authorized database administrator must verify the intended existing `user_id` and the OIDC `iss` and `sub` claims from a trusted source, then explicitly insert that mapping:

```sql
INSERT INTO user_identities (user_id, issuer, subject)
VALUES (<verified_user_id>, 'http://127.0.0.1:8081/realms/txnflow-local', '<verified_oidc_sub>');
```

After a mapped user authenticates, additional mappings can be provisioned through `POST /api/provisioning/identity-mappings`. The endpoint requires the authenticated BFF session, CSRF token, and separate server-side `TXNFLOW_IDENTITY_PROVISIONING_TOKEN`; requests must name the configured issuer and an explicit existing `userId` and `subject`. A duplicate issuer/subject is rejected. Email is never used for identity lookup or linking.

### Live login verification checklist

1. Confirm Keycloak discovery reports issuer exactly `http://127.0.0.1:8081/realms/txnflow-local` and the client secret is set in backend `.env`.
2. Confirm the backend health endpoint responds at `http://127.0.0.1:8080/api/health` and Vite is serving at `http://127.0.0.1:5173`.
3. Open `http://127.0.0.1:5173/oauth2/authorization/keycloak`; verify Keycloak receives an authorization-code request with PKCE `S256`, then sign in as the mapped ordinary user.
4. Verify callback returns through `/login/oauth2/code/keycloak`, session cookie is HttpOnly/SameSite=Lax, an owned resource is readable, another user's resource is denied, and operator endpoints return 403.
5. Sign out with CSRF protection; verify local session is invalidated and Keycloak logout returns to `http://127.0.0.1:5173/`.
6. Repeat with a separately mapped operator identity carrying `txnflow-operator`; verify operator routes succeed and audit/reviewer attribution uses that mapped TxnFlow identity.
7. Verify an unmapped identity is denied even when its email matches a TxnFlow user. Verify provisioning rejects anonymous requests, missing/incorrect token, missing CSRF, and duplicate mappings; only exercise successful provisioning with an authorized mapped session and the separate provisioning token.
8. Confirm ordinary state-changing requests without CSRF are rejected. Use disposable users/records and remove only those records after verifying.

## Windows-hosted Maven tests

The application defaults to `mysql:3306` for Compose. For tests run from Windows PowerShell, load the authorized local DB settings from the root `.env` and override only the host mapping to `127.0.0.1:3307`. The command below uses the repository-local Maven cache settings file; it does not print credentials or change production/Compose configuration.

```powershell
Set-Location C:\Users\shagun\TxnFlow
$localEnv = @{}
Get-Content .env | ForEach-Object {
  if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)\s*$') {
    $localEnv[$matches[1]] = $matches[2].Trim('"', "'")
  }
}
if ($localEnv['MYSQL_DATABASE'] -ne 'txnflow') { throw 'Expected MYSQL_DATABASE=txnflow' }
$env:MYSQL_HOST = '127.0.0.1'
$env:MYSQL_PORT = '3307'
$env:MYSQL_DATABASE = $localEnv['MYSQL_DATABASE']
$env:MYSQL_USER = $localEnv['MYSQL_USER']
$env:MYSQL_PASSWORD = $localEnv['MYSQL_PASSWORD']
try {
  mvn -s backend/target/isolated-settings.xml -f backend/pom.xml test
  $testExitCode = $LASTEXITCODE
} finally {
  Remove-Item Env:MYSQL_HOST, Env:MYSQL_PORT, Env:MYSQL_DATABASE, Env:MYSQL_USER, `
    Env:MYSQL_PASSWORD -ErrorAction SilentlyContinue
}
if ($testExitCode -ne 0) { throw "Maven tests failed with exit code $testExitCode" }
```

Phase 5C adds `database/migrations/V004__phase5c_review_retry_observability.sql`. V004 was previously applied and verified against the existing `txnflow` database; it adds risk-claim metadata, review history, attempt observations, and a queue index without resetting tables or modifying balances. The prior Phase 5C run passed the full Maven suite (22/22) and verified test cleanup and reconciliation; see `docs/implementation-roadmap.md`. A later readiness audit could not reconnect to MySQL at `127.0.0.1:3307`, so that audit did not rerun database-backed tests or independently recheck current balances. Apply V004 only on databases where it is not already applied, after V003, using the established migration procedure.

