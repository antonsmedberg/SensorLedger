# SensorLedger

[![Verify](https://github.com/antonsmedberg/SensorLedger/actions/workflows/verify.yml/badge.svg)](https://github.com/antonsmedberg/SensorLedger/actions/workflows/verify.yml)

**Condition monitoring for mining equipment** · Java 25 · Spring Boot 4.2 · Spring Security · JDBC

A gateway sends a bearing measurement from an underground conveyor. The server saves it, but the tunnel link drops before the gateway receives confirmation. Can the gateway send it again without corrupting the history?

SensorLedger accepts a repeat of the same reading and rejects a different measurement with the same identity. A reading that arrives late stays in the history without replacing the latest sample.

```mermaid
sequenceDiagram
    participant G as Kotlin gateway
    participant A as Java API
    participant D as SQL ledger
    G->>A: PUT /v1/readings/42/7
    A->>D: Insert asset 42, sequence 7
    D-->>A: Committed
    A--xG: 201 lost in transit
    G->>A: Retry the same frame
    A->>D: Unique key exists, compare fields
    A-->>G: 204 acknowledged
```

[API and design](docs/design.md) · [Storage](src/main/java/eu/smedberg/sensorledger/ReadingStore.java) · [HTTP tests](src/test/java/eu/smedberg/sensorledger/ApiTest.java) · [Kotlin gateway](https://github.com/antonsmedberg/MineRelay)

## Run the system

Use JDK 25, Bash, a C17 compiler with UBSan, curl, jq and OpenSSL on macOS or Linux. The two checkouts should be siblings. The demo uses a temporary database, generates disposable credentials and listens on loopback.

```sh
git clone https://github.com/antonsmedberg/MineRelay.git
git clone https://github.com/antonsmedberg/SensorLedger.git
cd MineRelay
./mvnw clean verify
./scripts/check-node.sh
cd ../SensorLedger
./mvnw clean verify
./scripts/run-pair.sh
```

The [demo](scripts/run-pair.sh) takes the backend offline, queues a C-generated sample, brings the service back, verifies the stored values, restarts it and replays the sample. Look for `Passed: offline buffering, delivery, restart and replay.`

## Run the API alone

From the checkout, run `./mvnw clean verify` for the Java suite. To keep the service running locally, generate two different keys.

```sh
umask 077
export LEDGER_INGEST_TOKEN="$(openssl rand -hex 32)"
export LEDGER_READ_TOKEN="$(openssl rand -hex 32)"
java -jar target/sensor-ledger-1.0.0.jar
```

The service binds to `127.0.0.1:8080`. Keep the read key out of the gateway. Store the generated values privately if another process needs them.

| Method | Route | Credential | Purpose |
| --- | --- | --- | --- |
| PUT | `/v1/readings/{asset}/{sequence}` | Ingest | Submit one 28-byte sample |
| GET | `/v1/readings/{asset}/{sequence}` | Read | Retrieve a specific sample |
| GET | `/v1/readings/{asset}/latest` | Read | Retrieve the highest sequence for an asset |

## Verification and delivery

The HTTP suite starts a real server and sends 16 concurrent copies of a reading. It expects one create and 15 replay acknowledgements. Other tests cover permission boundaries, malformed frames, chunked input and out-of-order delivery.

GitHub Actions runs the suite on JDK 25 and 27. The delivery job builds a pinned revision of MineRelay, exercises both packaged applications and uploads the tested JAR with its SHA-256 checksum on main. Each candidate is tied to a commit and retained for 14 days.

This is an independent engineering project using synthetic telemetry. It has no connection to live machinery. [Deployment boundaries](docs/design.md#deployment-boundaries) include what still needs testing before a field trial.
