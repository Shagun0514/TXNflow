# Isolated local Keycloak (development only)

This is an optional development identity provider. It uses a distinct Compose file/project, loopback port `8181`, an ephemeral tmpfs data directory, and a realm import. It does not reference the root Compose project, the existing Keycloak instance, or any persistent volume. The callback uses loopback port `15173` and the backend uses `18080` so this flow can run alongside an existing local app. Do not use this realm or its fixture client secret outside disposable local development.

## Start and stop

From the repository root, set a fresh local-only bootstrap password and keep it in a temporary file under `%TEMP%` for the lifetime of this isolated Compose project. Do not put the file in source control or print its contents:

```powershell
$secret = Read-Host 'Disposable local Keycloak admin password' -AsSecureString
$plainSecret = [Net.NetworkCredential]::new('', $secret).Password
$keycloakEnvFile = Join-Path $env:TEMP 'txnflow-keycloak-local.env'
[IO.File]::WriteAllText($keycloakEnvFile, "KC_BOOTSTRAP_ADMIN_USERNAME=txnflow-local-admin`nKC_BOOTSTRAP_ADMIN_PASSWORD=$plainSecret`n")
docker compose --env-file $keycloakEnvFile -p txnflow-keycloak-local -f keycloak/docker-compose.yml up -d
Remove-Variable plainSecret,secret
```

Wait until `http://127.0.0.1:8181/realms/txnflow-local/.well-known/openid-configuration` returns JSON with issuer `http://127.0.0.1:8181/realms/txnflow-local`. Realm import completes during startup; allow Keycloak to finish starting before using the realm. The fixed local client secret in the checked-in realm fixture is `txnflow-local-dev-only-change-before-sharing`; it is deliberately non-production and must be replaced before sharing a development environment. It is sent only from the backend process, never from Vite/browser code.

Use the separate project name and file when stopping it:

```powershell
docker compose --env-file $keycloakEnvFile -p txnflow-keycloak-local -f keycloak/docker-compose.yml down
Remove-Item $keycloakEnvFile
```

The realm and users live only in container tmpfs, so stopping/removing this isolated container discards them. Do not run the root Compose project for this setup.

## Configure TxnFlow

Run the backend on the host with these process variables. Keep the client secret server-side and leave it out of every `VITE_*` variable:

```powershell
$env:TXNFLOW_OIDC_ISSUER_URI = 'http://127.0.0.1:8181/realms/txnflow-local'
$env:TXNFLOW_OIDC_CLIENT_ID = 'txnflow-bff'
$env:TXNFLOW_OIDC_CLIENT_SECRET = 'txnflow-local-dev-only-change-before-sharing'
$env:TXNFLOW_OIDC_REDIRECT_URI = 'http://127.0.0.1:15173/login/oauth2/code/keycloak'
$env:TXNFLOW_OIDC_POST_LOGOUT_REDIRECT_URI = 'http://127.0.0.1:15173/'
$env:TXNFLOW_FRONTEND_URL = 'http://127.0.0.1:15173/'
$env:TXNFLOW_SESSION_COOKIE_SECURE = 'false'
$env:VITE_PROXY_TARGET = 'http://127.0.0.1:18080'
```

Set the disposable test/development database variables separately. The backend must connect only to that database during the procedure below; never point this setup at the existing persistent database. Start the backend with `SERVER_PORT=18080` and the frontend with Vite bound to port `15173`. Open `http://127.0.0.1:15173/oauth2/authorization/keycloak` to log in. Vite proxies the authorization and callback paths to the backend so the session cookie stays same-origin.

## Create users and map identities

In the Keycloak Admin Console at `http://127.0.0.1:8181/admin/`, open realm `txnflow-local`. Create users with a unique username, email, first name, and last name. Set an initial password with **Temporary** enabled, and require the user to replace it on first login. Do not use a real password. The imported client uses Authorization Code Flow, requires PKCE S256, has only the exact local callback and origin, and disables implicit and direct-access grants.

Create an ordinary user with realm role `txnflow-user` only. For an operator, additionally grant realm role `txnflow-operator` to that specific authorized identity. Keep `txnflow-provisioner` limited to explicitly trusted provisioners. Ordinary users must not receive either privileged role.

Before a user can log in to TxnFlow, explicitly map the exact OIDC issuer and `sub` claim to an existing TxnFlow `user_id` in the isolated database. Never infer the mapping from email. To obtain the subject, inspect the user session's ID token from the local Keycloak test flow or use an approved local administrator procedure; add the pair to the disposable database only:

```sql
INSERT INTO user_identities (user_id, issuer, subject)
VALUES (<existing_txnflow_user_id>,
        'http://127.0.0.1:8181/realms/txnflow-local',
        '<exact_keycloak_sub>');
```

The issuer and subject are case-sensitive identity keys. Unknown identities are denied even if their email matches a database user. The database unique constraint prevents one OIDC pair from being linked twice. The initial identity mapping must be seeded by an authorized database administrator; subsequent API provisioning is separately protected by both the `txnflow-provisioner` role and `TXNFLOW_IDENTITY_PROVISIONING_TOKEN`.

## Expected behavior

- Anonymous `/api/**` requests receive 401; the public health and CSRF-token endpoints are exceptions.
- A mapped ordinary user can use only their ownership-scoped customer APIs. Risk-review and operator adjustment routes return 403.
- A mapped operator with `txnflow-operator` can read and decide review items; decisions retain the authenticated TxnFlow actor ID and require CSRF.
- Login is Spring Security OIDC Authorization Code Flow with PKCE S256 and requests only the `openid` scope needed for the stable subject; email/profile claims are not used. Tokens are issuer-validated and the app uses a server-side 30-minute session, HttpOnly/SameSite=Lax cookie, and CSRF protection for state-changing requests.
- Logout is a CSRF-protected top-level POST, invalidates the local session, and redirects through Keycloak's OIDC logout endpoint. A session cookie from before logout must no longer authenticate API requests.

Live verification used a fresh tmpfs Keycloak realm and MySQL database: PKCE S256 login, ordinary-user identity mapping and operator denial, operator role mapping and review access, unmapped-identity rejection, HttpOnly/SameSite session-cookie attributes, CSRF-protected logout, and local-session invalidation. The existing unit/web tests also cover authorization, CSRF, role-claim parsing, provisioning, and session invalidation. The existing Keycloak instance and persistent database were not used.

### Development-only client credential

The confidential client secret in the imported realm is a fixed, public fixture value used only by this disposable local setup and its matching backend environment variable. Treat it as public. Never reuse it in production, staging, or a shared environment. For any non-disposable Keycloak instance, provision a new client secret and configure the backend separately.
