# SensorLedger API

## Run locally

From the repository root, run `./mvnw clean verify` with JDK 25. The commands below start the API and create the database in `./data`. Use a private checkout.

```sh
umask 077
export LEDGER_INGEST_TOKEN="$(openssl rand -hex 32)"
export LEDGER_READ_TOKEN="$(openssl rand -hex 32)"
java -jar target/sensor-ledger-1.0.0.jar
```

The API listens on `127.0.0.1:8080`. Use a separate terminal for requests. Give the gateway only the ingest key. The [automated demo](../scripts/run-pair.sh) handles the keys and process lifetimes for you.

## Contract

The [access policy](../src/main/java/eu/smedberg/sensorledger/AccessPolicy.java) requires two distinct 32-byte keys in lowercase hexadecimal. Pass the appropriate key in the `Authorization: Bearer <token>` header.

| Method | Route | Key | Result |
| --- | --- | --- | --- |
| PUT | `/v1/readings/{asset}/{sequence}` | Ingest | Save one binary reading |
| GET | `/v1/readings/{asset}/{sequence}` | Read | Retrieve a specific reading |
| GET | `/v1/readings/{asset}/latest` | Read | Retrieve the highest sample number for one asset |

The asset ID ranges from 1 to 4,294,967,295. The sequence ranges from 0 to 4,294,967,295. A PUT carries one [28-byte frame](https://github.com/antonsmedberg/MineRelay/blob/ae10efa5363dbf00a878c2c13ea5d25e49705d6e/docs/design.md#frame-v1) with `Content-Type: application/octet-stream`.

The [controller](../src/main/java/eu/smedberg/sensorledger/ReadingsController.java) reads at most 29 bytes. That extra byte lets it detect an oversized request without relying on a declared length. The [decoder](../src/main/java/eu/smedberg/sensorledger/Reading.java) checks the header, checksum and field ranges. The path must identify the same reading as the frame.

A GET for sample 7 from conveyor 42 returns the following values. I keep temperature in hundredths of a degree Celsius and vibration velocity in micrometres per second so a retry can be compared exactly.

```json
{
  "assetId": 42,
  "sequence": 7,
  "observedAtMs": 1797854400000,
  "temperatureCentiC": -1250,
  "vibrationUmPerS": 3120
}
```

| Status | Meaning |
| --- | --- |
| 200 | Reading found |
| 201 or 204 | New reading saved or an exact replay acknowledged |
| 400 | Invalid ID, sequence or frame |
| 401 or 403 | Missing or invalid key, or insufficient permission |
| 404 | Valid asset and sequence, but no matching reading |
| 409 | The same asset and sequence already hold different values |
| 413 or 415 | Oversized body or unsupported media type |
| 422 | The path and the binary frame disagree |

## Why a retry is safe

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
    A->>D: Read the existing row
    D-->>A: Same reading
    A-->>G: 204 acknowledged
```

The insert commits before the controller acknowledges the request. If another insert hits the [primary key](../src/main/resources/schema.sql), [ReadingStore](../src/main/java/eu/smedberg/sensorledger/ReadingStore.java) reads the saved row and compares every field. The API has no update or delete endpoint.

I chose sequence numbers for ordering because a gateway can upload older samples after an outage. A sensor must keep its counter across reboots. If it loses the counter or reaches the maximum, it needs a new identity before reusing a number.

## Deployment boundaries

I used file-backed H2 to keep this a single-machine example. The two keys separate reading from writing across the whole simulated fleet. They don’t identify individual gateways.

A field deployment would need per-device credentials, TLS, traffic limits, storage monitoring and tested recovery from power loss. All readings here are synthetic. The demo has no connection to real machinery.
