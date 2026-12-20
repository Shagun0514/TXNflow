# Transaction lifecycle

```mermaid
flowchart LR
  subgraph Financial status
    F0[PENDING] --> F1[PROCESSING]
    F1 --> F2[SUCCESS]
    F1 --> F3[ROLLED_BACK]
    F0 --> F4[FAILED]
  end
  subgraph Risk status
    R0[NOT_ASSESSED] --> R1[ASSESSING]
    R1 --> R2[ASSESSED]
    R1 --> R3[UNAVAILABLE]
    R2 --> R4[PENDING_REVIEW]
    R3 --> R1
    R4 --> R2
  end
```

These are orthogonal axes: financial status (`PENDING`, `PROCESSING`, `SUCCESS`, `FAILED`, `ROLLED_BACK`) and risk status (`NOT_ASSESSED`, `ASSESSING`, `ASSESSED`, `UNAVAILABLE`, `PENDING_REVIEW`). A risk-unavailable request stays financially PENDING. A HIGH result is financially PENDING and risk PENDING_REVIEW. Approval does not bypass account revalidation.

```mermaid
sequenceDiagram
  participant C as Client
  participant A as Spring API
  participant D as MySQL
  participant R as Risk API
  C->>A: transfer + idempotency key
  A->>D: claim key/hash and persist PENDING transaction
  D-->>A: transaction id
  A->>R: assess features (no DB transaction held)
  alt unavailable
    R--xA: timeout/error
    A->>D: risk_status=UNAVAILABLE + audit
    A-->>C: pending, retryable
  else high
    R-->>A: HIGH
    A->>D: PENDING_REVIEW + audit
    A-->>C: pending review
  else low or medium
    R-->>A: eligible assessment
    A->>D: begin short transaction; lock accounts ascending; revalidate; update balances; post pair; audit; SUCCESS
    D-->>A: commit
    A-->>C: result
  end
```

## Transfer API contract
`POST /api/transactions/transfer` requires `Idempotency-Key` and JSON `senderAccountId`, `receiverAccountId`, `amount`, and `currency`. Optional `deviceId` is a simulator behavior token; Spring stores only its SHA-256 hash. A completed first transfer returns 201; same-key completed replay returns 200. A transaction held for review/assessment returns 202 with its financial and risk statuses. If scoring is unavailable, the API returns 503 with a safe retryable message; the pending transaction and idempotency claim remain durable. Retrying the same key and identical payload can reassess; changed payload returns 409. Invalid amount/currency/self-transfer returns 400; missing account 404; inactive account or insufficient balance 409. API errors never expose stack traces or submitted device identifiers.

`POST /api/accounts/{id}/deposit` and `/withdraw` require the `txnflow-operator` authority mapped from the trusted Keycloak realm-role ID-token claim `realm_access.roles`. Ordinary users and requests with missing or malformed operator claims are denied. The old `X-Operator-Token` header is not accepted.

## Risk-gated transfer flow
Transfer initiation commits a PENDING transaction, idempotency hash, and `TRANSFER_REQUESTED` audit row. The claim transaction locks both account parents in ascending account ID order before its FK-bearing insert. Spring then claims the assessment (`ASSESSING`) and builds a repeatable-read, read-only feature snapshot from prior transaction history and account age. That database transaction ends before HTTP. FastAPI only receives the versioned 16-feature vector; it has no database access. The score and model metadata are validated and persisted in a separate short transaction.

LOW/MEDIUM continue to the financial transaction; HIGH remains financially PENDING and risk PENDING_REVIEW pending a human decision. UNAVAILABLE remains financially PENDING and idempotency PENDING; Spring returns 503 and the same request can retry. The risk service is not part of a distributed transaction. If assessment succeeds but the financial write later fails, the assessment and audit remain while the financial transaction rolls back and is marked FAILED/ROLLED_BACK. The financial transaction reacquires both account rows in ascending order with `SELECT ... FOR UPDATE`, revalidates account status/currency/funds, then atomically updates balances, posts the matching debit/credit pair, completes idempotency, marks SUCCESS, and writes audit events. A different payload under the same key conflicts.

Deposit and withdrawal endpoints require the mapped `txnflow-operator` authority. They lock and update one active INR account and atomically append a `balance_adjustments` row and audit event. The authenticated mapped `user_id` is stored as the stable actor ID in adjustment and audit rows. These external adjustments are explicitly outside the transfer double-entry ledger.

The serving API schema, exact feature order, response fields, thresholds, and retry rules are specified in [the risk API contract](risk-api-contract.md). Compose has backend and risk service definitions, but Docker image startup could not be validated in this environment because the Docker engine was unavailable.
