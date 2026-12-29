# CampusHub Backend — System Architecture

> **Modular Monolith** core orchestrating P2P student commerce (sale & rental), PayOS collections, order settlement, user wallets and admin-approved payouts, eKYC identity verification, and a 2-phase Smart Locker Kiosk protocol.

[![CampusHub Backend CI](https://github.com/canhhocit/CampusHub-Backend/actions/workflows/ci.yml/badge.svg)](https://github.com/canhhocit/CampusHub-Backend/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-17-orange.svg)](https://openjdk.java.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.4.1-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-blue.svg)](https://www.postgresql.org/)
[![Flyway](https://img.shields.io/badge/Flyway-V1--V33-red.svg)](https://flywaydb.org/)

**CampusHub Ecosystem:** [CampusHub-Frontend](https://github.com/canhhocit/CampusHub-Frontend) · **CampusHub-Backend** · [CampusHub-OCR](https://github.com/canhhocit/CampusHub-OCR)

![Paid order → Settlement → Ledger entries](docs/media/flow.svg)

In this QA example, a completed sale credits 95,000 VND to the seller and records 5,000 VND in platform fees. The fee rate shown belongs to this test case.

[QA report and workbook](https://github.com/canhhocit/CampusHub-Deployment/tree/main/srs/docs)

![Web simulator · Select B03, enter the sample PIN, deposit a parcel and close the door](https://raw.githubusercontent.com/canhhocit/CampusHub-Frontend/main/docs/media/locker.gif)

---

## Getting started

Use JDK 17, Maven and a dedicated PostgreSQL database. Copy [the environment template](.env.example) to `.env` and supply the variables to the backend process. The [deployment guide](https://github.com/canhhocit/CampusHub-Deployment) covers Compose, the reverse proxy, credentials and operational checks.

```sh
mvn test
mvn spring-boot:run
```

The default test suite uses H2. To validate the migration chain, set `CAMPUSHUB_TEST_DB_URL` to `jdbc:postgresql://localhost:5432/campushub_test`, supply `CAMPUSHUB_TEST_DB_USER` and `CAMPUSHUB_TEST_DB_PASSWORD`, then run `mvn -Ppostgres-integration verify`. Use a disposable local database.

## 1. System Context & Trust Boundaries

`CampusHub-Backend` is the **single source of truth and authorization authority** for the entire platform. In production, neither PostgreSQL nor the AI microservice (`CampusHub-OCR`) is exposed to the public internet—all ingress terminates at Nginx and traverses an isolated Docker `internal` bridge network.

```mermaid
flowchart LR
    CLIENT["Browser / PWA<br/>(CampusHub-Frontend)"] -->|HTTPS| EDGE["Tailscale Funnel<br/>TLS Edge"]
    EDGE -->|HTTP :80| NGINX["Nginx Reverse Proxy<br/>(external + internal)"]
    NGINX -->|/api/*| BE["CampusHub-Backend<br/>Spring Boot 3.4.1 (:8080)"]

    subgraph INTERNAL["Docker Isolated Network (internal: true)"]
        BE --> PG[("PostgreSQL 16<br/>Flyway V1–V33")]
        BE -.->|"Optional Cache / Lock"| RD[("Redis / Caffeine Fallback")]
        BE -->|"REST + X-Internal-Api-Key<br/>+ X-Request-ID"| OCR["CampusHub-OCR<br/>FastAPI (:7860)"]
    end

    BE -->|HTTPS collections and approved payouts| PAYOS["PayOS Gateway"]
    PAYOS -->|Signed payment webhook| EDGE
    BE -->|HTTPS Verified Media Upload| CLD["Cloudinary CDN"]
    BE -->|HTTPS ID Token Verification| GOOGLE["Google Identity"]
    BE -->|SMTP| MAIL["Mail Provider"]
```

---

## 2. Internal Architecture — Modular Monolith

The codebase follows **Package-by-Feature (Vertical Modules)** combined with a clean **Layered Architecture** (`controller` → `service` → `repository` → `entity/dto`) and shared cross-cutting primitives (`common`, `infrastructure`).

```text
com.campushub
├── common/                 # Cross-cutting: security (JWT, AES-256-GCM, correlation ID),
│   │                       # config, exception mapping, email, bootstrap
├── infrastructure/         # External adapters & resilience primitives
│   ├── idempotency/        # Idempotency guards for financial & webhook flows
│   ├── ocr/                # Typed RestClient, timeout/fail-closed policy, API key header
│   └── redis/              # Optional Redis cache/lock with in-memory fallback
└── modules/                # 15 bounded domain modules
    ├── auth/               # Email/password + Google OAuth, JWT + HttpOnly refresh rotation
    ├── user/               # Profiles, roles, account lifecycle
    ├── identity/           # 3-step eKYC session state machine (OCR → Liveness → Face 1:1)
    ├── marketplace/        # Listings (SALE / RENT / BOTH), saved searches, product offers
    ├── upload/             # Centralized media proxy (MIME + magic-byte validation → Cloudinary)
    ├── locker/             # Stations, compartments, 2-phase Kiosk sessions, locker incidents
    ├── order/              # Order lifecycle, escrow, rental returns, order chat, expiry scheduler
    ├── payment/            # PayOS QR pay-in, HMAC webhook verification, explicit simulation mode
    ├── wallet/             # Wallet ledger, holds, bank accounts, payout reconciliation
    ├── dispute/            # Evidence-backed disputes & admin resolution workflows
    ├── review/             # Post-transaction buyer/seller ratings
    ├── notification/       # In-app notifications linked to domain references
    ├── admin/              # Platform analytics, payout approvals, user/locker governance
    ├── audit/              # Immutable security & financial audit trail
    └── ping/               # Lightweight liveness probe (/api/v1/ping)
```

### Architectural Rationale (Why Modular Monolith + Dedicated AI Sidecar?)
- **ACID consistency across commerce domains:** Order creation, compartment locking, escrow accounting, and wallet ledger updates execute inside single PostgreSQL transactions—eliminating distributed saga complexity while keeping module boundaries explicit.
- **Polyglot isolation for ML inference:** Computer vision (PaddleOCR + OpenCV ONNX) has heavy native CPU/memory footprints and Python dependencies, so it is isolated in `CampusHub-OCR` behind an internal REST contract with strict timeouts and fail-closed semantics.

---

## 3. Core Domain Flows & State Machines

### 3.1 Order & 2-Phase Smart Locker Lifecycle

```mermaid
stateDiagram-v2
    [*] --> PENDING_SELLER : Buyer places order / accepts offer
    PENDING_SELLER --> AWAITING_DEPOSIT : Seller accepts + Locker compartment locked
    PENDING_SELLER --> REJECTED : Seller rejects
    PENDING_SELLER --> CANCELLED : Buyer cancels / timeout

    AWAITING_DEPOSIT --> READY_FOR_PICKUP : Phase 1 Unlock (Order#) → Phase 2 Sensor=PRESENT + Close
    READY_FOR_PICKUP --> COMPLETED : Sale · Phase 1 Unlock (6-digit PIN) → Phase 2 Sensor=EMPTY + Close
    READY_FOR_PICKUP --> RENTING : Rental · Buyer picks up item

    RENTING --> AWAITING_RETURN_DEPOSIT : Buyer initiates return
    AWAITING_RETURN_DEPOSIT --> READY_FOR_RETURN_PICKUP : Phase 1 Unlock → Phase 2 Sensor=PRESENT + Close
    READY_FOR_RETURN_PICKUP --> COMPLETED : Owner picks up return → Escrow & deposit settled
```

### 3.2 Concurrency, Integrity & Resilience Patterns

| Concern | Mechanism Implemented |
|---|---|
| **Double-booking / Race conditions** | Optimistic locking (`@Version`) on products/orders + pessimistic locking on locker compartment allocation |
| **Financial & Webhook Idempotency** | HMAC signature verification on PayOS webhooks + idempotency key tracking preventing duplicate wallet credits |
| **Smart Locker PIN Security** | 6-digit PIN stored with BCrypt verification hash + AES-256-GCM encryption for controlled display, attempt throttling, and automatic expiration scheduler |
| **Session Security** | Stateless short-lived JWT Access Token + rotating `HttpOnly` Refresh Token cookie with token-reuse detection and revocation blacklist |
| **eKYC Trust Model** | Backend owns `IdentityVerificationAttempt` state; `CampusHub-OCR` only returns extracted fields & scores. Any OCR/PAD failure fails **closed** |
| **Observability** | `RequestCorrelationFilter` propagates sanitized `X-Request-ID` across MDC logs and outbound OCR calls; `AuditLog` records sensitive actions |

---

### 3.3 Payments and withdrawals

All amounts are in VND. The backend tracks settlement by order and wallet entry. This accounting model does not provide a separate escrow bank account.

| Action | Endpoint under `/api/v1` | Result |
| --- | --- | --- |
| Start payment | `POST /orders/{id}/pay` | Creates or reuses a PayOS link and QR payload. |
| Verify payment | `POST /payments/payos/webhook` | Checks the signature, order and amount before marking the order paid. |
| Read payment | `GET /orders/{id}/payment-status` | Returns the stored status and payment details. |
| Request withdrawal | `POST /wallet/withdraw` | Moves available funds to the frozen balance. An optional `refundTransactionId` links an eligible order or deposit refund. |
| Read transfer mode | `GET /admin/payouts/mode` | Returns true when PayOS submission is enabled. |
| Confirm manual transfer | `POST /admin/payouts/{id}/approve` | Requires the actual transfer reference in manual mode. |
| Authorize PayOS | `POST /admin/payouts/{id}/payos` | Queues a transfer for a pending request. |
| Reject request | `POST /admin/payouts/{id}/reject` | Releases the hold on a pending request. |

**Admin approval is required in both modes.** `PAYOS_PAYOUT_ENABLED` defaults to false. PayOS mode requires separate payout credentials and disabled simulation. The [worker](src/main/java/com/campushub/modules/wallet/service/PayOsTransfers.java) records its first attempt before network I/O. Subsequent checks look up the same reference. Unknown or mismatched results keep the funds frozen for review. Disabling PayOS also stops polling.

## 4. Data Architecture

- **Primary Store:** PostgreSQL 16 managed strictly via **Flyway migrations (`V1` → `V33`)** covering auth, Google OAuth, marketplace, saved searches, product offers, orders, order chat, payments, wallet ledger, lockers, locker incidents, eKYC attempts, disputes, reviews, notifications, and audit logs.
- **Caching & Rate Limiting:** Caffeine local cache by default with optional Redis backing (`REDIS_ENABLED`), plus per-client rate limiting on sensitive auth and Kiosk endpoints.

---

## 5. CI/CD & Deployment Architecture

A successful CI run on a push to main can trigger deployment. Include `[skip cd]` in the head commit message to run CI without deploying. Manual deployment is restricted to main.

```mermaid
flowchart LR
    PUSH["git push → main"] --> CI["GitHub Actions (ubuntu-latest)<br/>1. Maven Unit & API Tests<br/>2. PostgreSQL Integration & Flyway Verify"]
    CI -->|workflow_run: success| CD["Self-Hosted Runner (Ubuntu VM)<br/>git fetch & reset --hard origin/main"]
    CD --> BUILD["docker compose build backend<br/>(Multi-stage Maven → JRE 17 Alpine)"]
    BUILD --> UP["docker compose up -d backend"]
    UP --> HC["Health Check Loop (≤120s)<br/>container :8080/api/v1/ping + nginx /api/v1/ping"]
```

- **Container Runtime:** Multi-stage `Dockerfile` (`maven:3.9.6-eclipse-temurin-17-alpine` → `eclipse-temurin:17-jre-alpine`), running as non-root user `spring`, JVM tuned with G1GC and `-XX:+ExitOnOutOfMemoryError`.
- **Network Isolation:** Container listens on internal port `8080` only; host exposure is strictly mediated through Nginx on port `80` and TLS-terminated at Tailscale Funnel.
