# TxnFlow

TxnFlow is an educational transaction-processing and financial-consistency simulator. It does not connect to payment rails or process real money.

## Current milestone

Phases 1 through 5B are implemented: relational schema and opening snapshots; Spring JDBC transaction engine; tested MySQL concurrency lab; offline synthetic ML baseline and robustness audit; standalone FastAPI risk scorer; and fail-closed Spring integration. The demo account total remains INR 12,500.0000. Risk service contract, score policy, retry behavior, and limitations are in [the risk API contract](docs/risk-api-contract.md). The current model remains experimental and is not validated for real-world fraud detection. React dashboard and a human review queue/approval flow remain future work.

## Prerequisites

Java 21, Maven Wrapper, Python, Node.js, Git, Docker/Compose, and MySQL 8.x. Current local Compose port mapping is `127.0.0.1:3307` to MySQL container port `3306`.

## Database

Copy `.env.example` to `.env` only for a fresh local setup and supply local passwords. Existing Compose MySQL data is persistent in `mysql_data`; do not use `docker compose down -v` unless intentionally deleting that local volume. Initialization scripts run only when the data directory is empty. The current database has already been seeded and verified; no reset is needed.

Start/check the MySQL service with `docker compose up -d mysql`, `docker compose ps`, and `docker compose logs mysql`. In this workspace, the Docker API is permission denied, but the existing `txnflow` database is reachable at port 3307.

Existing MySQL volumes are not initialized or upgraded by Docker Compose. Before running the updated backend against an existing database, check its schema and apply only missing migrations in order: V002 if opening snapshots are absent, V003 if `device_hash` is absent, then V004, V005, and V006 as needed. Never rerun already-applied `ALTER TABLE` migrations. The migrations are additive and preserve financial rows and balances; the Compose MySQL volume and host-port mapping are unchanged.

Fresh Compose databases are initialized in this order: `schema.sql`, `indexes.sql`, `seed.sql`, V002 (to capture seeded opening balances), V004, V005, and V006. The base schema already contains the V002 tables and V003 `device_hash` column, so fresh initialization skips V003 DDL and records it as part of the schema baseline. Applied versions are recorded in `schema_migrations`. Docker's initialization scripts run only when MySQL creates an empty data directory; they do not upgrade an existing `mysql_data` volume. Apply required migrations to existing databases through the established migration procedure. Backend health reports `schema: DOWN` until all required application tables, columns, and risk-status constraints are present.

## Backend

See [backend/README.md](backend/README.md) for environment variables, Windows local run instructions, endpoints, and tests. Inside Compose, datasource defaults use host `mysql` and port `3306`. From Windows use `MYSQL_HOST=127.0.0.1` and `MYSQL_PORT=3307`.

Run the standalone risk scorer locally using [the risk service instructions](docs/risk-api-contract.md). Compose defines MySQL, risk service, and backend. The risk HTTP address from the backend container is `http://risk-service:8000`; the host API is at `http://localhost:8080`.

Before building the risk-service image from a fresh checkout, prepare its ignored XGBoost model artifact and evaluation report using the Python version and commands in [the ML model preparation guide](docs/ml-pipeline.md#risk-service-model-artifact-preparation). Compose does not train or fetch a model during image build.

Phase 4 Maven tests used installed Maven 3.10.0 because the Maven Wrapper distribution download fails with a PowerShell TLS receive error. The recorded concurrency run observed no MySQL deadlocks or lock timeouts after applying claim-time account lock ordering. The engine does not yet retry deadlocks. These results do not establish production capacity or correctness outside the tested scenarios. Seeded balances remain unchanged.
