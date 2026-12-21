# TxnFlow
### Transaction Processing & Consistency Simulator

**Engineering reliable financial transactions through atomic processing, concurrency control, idempotency, and intelligent risk assessment.**

TxnFlow is a full-stack transaction-processing simulator designed to explore the engineering challenges behind reliable financial systems. It combines a Java-based transaction engine, a double-entry ledger, a Python machine-learning risk service, and an operator-controlled risk management workflow.

Rather than treating a financial transfer as a simple debit-credit operation, TxnFlow focuses on what happens when requests are duplicated, transactions execute concurrently, services become unavailable, or suspicious activity needs human intervention.

> **Project status:** Active development · Educational and experimental simulator · Not a production banking or payment platform.

---

## Overview

Financial systems must do more than move money between accounts. They must ensure that transactions remain correct under failures, concurrent requests, duplicate submissions, and uncertain risk assessments.

TxnFlow explores these challenges through an integrated system that demonstrates:

- Atomic financial transfers and database consistency.
- Idempotent request handling to prevent duplicate execution.
- Concurrency control using database-level locking.
- Double-entry ledger recording and transaction auditing.
- Machine-learning-based transaction risk assessment.
- Controlled operator review and risk-service recovery.
- Secure authentication and role-based access control.

The system separates financial transaction execution from risk assessment, allowing the backend to remain responsible for financial correctness while a dedicated ML service evaluates transaction risk.

---

## System Architecture

TxnFlow is organised into independently structured application components.

```text
                         ┌─────────────────────────┐
                         │      React Frontend     │
                         │   TypeScript + Vite     │
                         └────────────┬────────────┘
                                      │
                                HTTP / REST
                                      │
                         ┌────────────▼────────────┐
                         │     Spring Boot API     │
                         │       Java 21           │
                         │                         │
                         │  Authentication &       │
                         │  Transaction Processing │
                         │  Risk Decisioning       │
                         │  Operator Workflows     │
                         └──────┬───────────┬──────┘
                                │           │
                     ┌──────────▼───┐  ┌────▼─────────────┐
                     │    MySQL     │  │  Python Risk     │
                     │              │  │    Service       │
                     │ Accounts     │  │                  │
                     │ Transactions │  │ FastAPI          │
                     │ Ledger       │  │ XGBoost          │
                     │ Audit Logs   │  │ Risk Inference   │
                     │ Risk Reviews │  └──────────────────┘
                     └──────────────┘

                         ┌───────────────────┐
                         │      Keycloak     │
                         │   OIDC / PKCE     │
                         │ Identity & Roles  │
                         └───────────────────┘
```

### Component Responsibilities

| Component | Technology | Responsibility |
|---|---|---|
| Frontend | React, TypeScript, Vite | Application interface and operator dashboard |
| Backend | Java 21, Spring Boot | Business logic, transaction processing and security |
| Database | MySQL | Persistent accounts, transactions, ledger and audit records |
| Risk Service | Python, FastAPI | ML model inference and risk assessment |
| ML Pipeline | Python, XGBoost, scikit-learn | Synthetic data generation, feature engineering, training and evaluation |
| Identity Provider | Keycloak | Authentication and identity management |
| Containerisation | Docker, Docker Compose | Containerised backend, database and risk-service environment |

---

## Core Features

### 1. Reliable Transaction Processing

The transaction engine is designed around financial correctness and database consistency.

- Uses `BigDecimal` for precise monetary calculations.
- Performs debit and credit operations within database transactions.
- Uses database locking to control concurrent account updates.
- Acquires account locks in a consistent order to reduce deadlock risk.
- Validates transaction amounts, accounts, ownership and available balances.
- Uses rollback behaviour when a critical database operation fails.

### 2. Idempotency and Duplicate Request Protection

Network failures and repeated client submissions can cause the same transaction request to reach a backend multiple times.

TxnFlow uses idempotency keys to identify repeated requests.

- Previously processed requests can return their existing result.
- The same idempotency key cannot be silently reused for a different transaction payload.
- Helps prevent duplicate financial execution caused by retries.

### 3. Double-Entry Ledger and Auditability

The system maintains separate account balances and ledger records.

For a successful transfer:

- The sender receives a debit entry.
- The recipient receives a corresponding credit entry.
- The transfer is recorded in the transaction history.
- Relevant system operations are recorded in audit logs.

This provides a record of financial movement and supports consistency checks.

### 4. Machine Learning Risk Assessment

TxnFlow integrates a separate Python-based risk service to assess transaction risk.

The ML pipeline includes:

- Synthetic transaction data generation.
- Feature engineering and preparation.
- Dataset splitting.
- XGBoost model training.
- Model evaluation and robustness analysis.
- Model inference through a FastAPI service.

The Java backend sends transaction features to the risk service and applies its configured risk policy to the returned assessment.

### 5. Operator-Based Risk Review

Transactions requiring manual intervention can enter an operator review workflow.

Authorised operators can:

- View pending risk reviews.
- Inspect transaction information.
- Approve or reject pending high-risk transactions.
- Provide mandatory decision notes.
- Record operator identity and decision history.

Operator decisions are enforced by the backend rather than relying solely on frontend visibility.

### 6. Risk-Service Failure Handling and Recovery

A risk-service outage should not cause the application to silently bypass risk assessment.

TxnFlow implements:

- Bounded automatic retry handling.
- Tracking of risk-assessment attempts.
- An operator-authorised manual recovery endpoint.
- Mandatory recovery notes.
- A maximum of three manual recovery attempts.
- Claim-token fencing to prevent stale responses from overwriting newer recovery results.
- Audit records for recovery actions.

Manual recovery requests another risk assessment. It does not automatically approve a high-risk transaction.

### 7. Authentication and Application Security

The application integrates Keycloak through OpenID Connect.

Implemented security mechanisms include:

- Authorisation Code Flow with PKCE (S256).
- Server-side application sessions.
- CSRF protection.
- Customer and operator role separation.
- Backend-enforced operator authorisation.
- Account ownership checks.
- Identity mapping between Keycloak and application users.

---

## Transaction Lifecycle

A transaction follows a controlled processing workflow rather than immediately modifying account balances.

```text
Transaction Request
        │
        ▼
Request Validation
        │
        ▼
Idempotency Check
        │
        ▼
Transaction Risk Assessment
        │
        ▼
Configured Risk Policy
        │
        ├───────────────┐
        │               │
   Normal Path      High-Risk Path
        │               │
        │          Operator Review
        │               │
        │          Approve / Reject
        │               │
        └───────┬───────┘
                │
                ▼
       Financial Execution
                │
                ▼
       Atomic Debit / Credit
                │
                ▼
       Ledger & Audit Records
                │
                ▼
       Transaction Outcome
```

If the risk service becomes unavailable, the configured retry and recovery workflow applies instead of automatically treating the transaction as safe.

---

## Machine Learning Pipeline

The ML component is developed separately from the core transaction engine.

### Pipeline

```text
Synthetic Transaction Generation
              │
              ▼
       Feature Engineering
              │
              ▼
       Dataset Preparation
              │
              ▼
        Model Training
              │
              ▼
       Model Evaluation
              │
              ▼
       XGBoost Model
              │
              ▼
       FastAPI Risk Service
              │
              ▼
       Backend Risk Decision
```

### Machine Learning Technologies

| Technology | Purpose |
|---|---|
| Python | ML development and data processing |
| XGBoost | Gradient-boosted decision tree model |
| scikit-learn | ML utilities and evaluation |
| NumPy | Numerical operations |
| pandas | Dataset processing |
| FastAPI | Model inference API |

**Important research limitation:** The current model is trained and evaluated using synthetic transaction data. Its results are experimental and do not establish real-world fraud detection performance. The model's probabilities should not be treated as calibrated financial risk probabilities.

---

## Technology Stack

**Backend**
- Java 21
- Spring Boot
- Maven
- JDBC / SQL
- Spring Security

**Frontend**
- React
- TypeScript
- Vite
- CSS

**Database**
- MySQL 8.x

**Machine Learning**
- Python
- XGBoost
- scikit-learn
- NumPy
- pandas
- FastAPI

**Security**
- Keycloak
- OpenID Connect
- OAuth 2.0
- PKCE
- CSRF protection
- Server-side sessions

**DevOps and Tools**
- Docker
- Docker Compose
- Git
- GitHub

---

## Repository Structure

```text
TXNflow/
│
├── backend/
│   ├── src/
│   │   ├── main/
│   │   │   ├── java/com/txnflow/
│   │   │   │   ├── config/
│   │   │   │   ├── controller/
│   │   │   │   ├── dto/
│   │   │   │   ├── exception/
│   │   │   │   ├── model/
│   │   │   │   ├── repository/
│   │   │   │   ├── risk/
│   │   │   │   └── service/
│   │   │   └── resources/
│   │   └── test/
│   ├── Dockerfile
│   └── pom.xml
│
├── database/
│   ├── migrations/
│   ├── schema.sql
│   ├── seed.sql
│   └── indexes.sql
│
├── docs/
│   ├── architecture.md
│   ├── concurrency.md
│   ├── database-design.md
│   ├── implementation-roadmap.md
│   ├── keycloak-local.md
│   ├── ml-pipeline.md
│   ├── ml-robustness-audit.md
│   ├── risk-api-contract.md
│   └── transaction-flow.md
│
├── frontend/
│   └── src/
│       ├── api/
│       ├── components/
│       └── App.tsx
│
├── keycloak/
│   ├── docker-compose.yml
│   └── realm/
│
├── ml/
│   ├── config/
│   ├── src/
│   ├── tests/
│   └── requirements-model.txt
│
├── risk-service/
│   ├── app/
│   ├── tests/
│   └── Dockerfile
│
├── docker-compose.yml
├── .dockerignore
├── .gitignore
└── README.md
```

---

## Getting Started

### Prerequisites

Install the following tools before setting up the application:

- Java 21
- Maven (or use the included Maven wrapper)
- Python compatible with the project's pinned ML dependencies
- Node.js and npm
- Docker Desktop with Docker Compose
- Git

### 1. Clone the repository

```bash
git clone https://github.com/Shagun0514/TXNflow.git
cd TXNflow
```

### 2. Configure environment variables

Create a local `.env` file using the supplied `.env.example` as a reference.

Review the configuration requirements before starting the services.

Do not commit `.env` or put real credentials in the repository.

### 3. Start the containerised services

```bash
docker compose up -d --build
```

The root Compose configuration provides the MySQL database, Spring Boot backend and Python risk service.

### 4. Configure Keycloak

Follow the dedicated local authentication setup:

[`docs/keycloak-local.md`](docs/keycloak-local.md)

Keycloak is managed separately from the root Compose stack. Use only disposable local-development credentials.

### 5. Start the frontend

```bash
cd frontend
npm install
npm run dev
```

Vite will display the local development URL in the terminal.

**Note:** The frontend and Keycloak are not currently part of one fully integrated, verified one-command Compose startup.

### 6. ML pipeline

The ML pipeline, model dependencies, configuration and execution guidance are documented separately:

[`docs/ml-pipeline.md`](docs/ml-pipeline.md)

Use the documented pipeline to prepare data and model artifacts. Generated artifacts are intentionally excluded from Git.

---

## Testing and Verification

Testing is an important part of TxnFlow because transaction correctness must be verified under normal and failure conditions.

The project includes backend tests for:

- Transaction execution.
- Concurrent transaction workloads.
- Idempotency and transaction consistency.
- Risk-assessment behaviour.
- Retry scheduling.
- Operator authorisation.
- Account ownership.
- Authentication and CSRF protection.
- Identity mapping.
- Risk-service communication.

The ML pipeline includes tests for data generation, model processing and robustness-related functionality.

Previously recorded verification includes:

- 29 passing tests across selected transaction, concurrency, retry and operator-authorisation suites.
- 32 passing tests in a fresh-database initialisation test run.
- 89 passing tests in the Phase 2 risk-recovery test suite.
- A 20-assertion isolated browser authentication end-to-end verification.

These are results from specific development test runs, not a claim that every possible workflow or deployment configuration has been validated.

---

## Current Development Status

| Area | Status |
|---|---|
| Spring Boot backend | Implemented |
| Account and transaction APIs | Implemented |
| Atomic transaction processing | Implemented |
| Idempotency handling | Implemented |
| Concurrency control | Implemented |
| Ledger and audit infrastructure | Implemented |
| Python ML pipeline | Implemented |
| XGBoost risk inference service | Implemented |
| Keycloak authentication | Implemented |
| Operator review and recovery | Implemented |
| Customer transfer initiation UI | Pending |
| Complete integrated deployment workflow | Pending |
| Further recovery crash-handling improvements | Pending |
| Real-world fraud-data validation | Not yet performed |

### Known Limitations

TxnFlow is an evolving engineering project.

- The current frontend does not yet expose the complete customer transfer-initiation journey.
- The ML pipeline uses synthetic data and has not been validated on real banking transactions.
- Recovery workflows need further improvements for abandoned claims following process crashes.
- The root Compose setup does not currently provide a fully integrated frontend and Keycloak deployment.
- Existing database migrations must be reviewed against the target database before application; the latest migration should not be assumed to have been applied to every existing database.

---

## Engineering Concepts Demonstrated

TxnFlow brings together several important software engineering principles:

- ACID transactions and database consistency.
- Double-entry bookkeeping.
- Idempotent API design.
- Concurrent transaction processing.
- Database locking and deadlock prevention.
- Service-to-service communication.
- Machine-learning inference integration.
- Failure handling and bounded retries.
- Human-in-the-loop risk decisioning.
- Identity management and role-based security.
- Auditability and operational recovery.

The objective is not simply to demonstrate a successful money transfer, but to explore how a transaction-processing system can maintain correctness when different parts of the application encounter failures or unexpected behaviour.

---

## Documentation

For a deeper understanding of the implementation, refer to:

| Document | Description |
|---|---|
| [Architecture](docs/architecture.md) | Overall system design |
| [Transaction Flow](docs/transaction-flow.md) | Transaction processing lifecycle |
| [Database Design](docs/database-design.md) | Database structure and relationships |
| [Concurrency](docs/concurrency.md) | Locking and concurrent transaction handling |
| [Risk API Contract](docs/risk-api-contract.md) | Backend and ML service communication |
| [ML Pipeline](docs/ml-pipeline.md) | Data generation, training and evaluation |
| [ML Robustness Audit](docs/ml-robustness-audit.md) | Robustness evaluation |
| [Implementation Roadmap](docs/implementation-roadmap.md) | Development phases and progress |
| [Keycloak Local Setup](docs/keycloak-local.md) | Local authentication configuration |

---

## Project Philosophy

**A financial transaction is not successful merely because money was debited and credited. It is successful when the system can guarantee that the operation was valid, consistent, traceable, and handled correctly even when something goes wrong.**

TxnFlow is an exploration of that engineering challenge.

---

**Built as an educational software engineering project exploring reliable transaction processing, distributed application architecture, machine learning integration, and secure backend systems.**
