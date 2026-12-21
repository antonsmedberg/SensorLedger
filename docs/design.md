# How SensorLedger handles a lost acknowledgement

The gateway owns delivery. The service owns the history. Keeping those responsibilities separate makes a connection loss a repeatable test case.

## Request path

1. [Spring Security](../src/main/java/eu/smedberg/sensorledger/AccessPolicy.java) authenticates a bearer token. A writer can submit measurements and a reader can retrieve them. Neither can use the other role.
2. [The controller](../src/main/java/eu/smedberg/sensorledger/ReadingsController.java) reads at most 29 bytes from the request stream, enough to distinguish a complete 28-byte sample from an oversized one. It verifies the asset and sequence in the path against the body.
3. [The decoder](../src/main/java/eu/smedberg/sensorledger/Reading.java) validates the [v1 format](https://github.com/antonsmedberg/MineRelay/blob/e172b995f7f332451820b63e88c15f761eb6eac3/docs/design.md) and CRC-32C before interpreting the sensor values. The CRC protects against accidental corruption. It cannot authenticate a sensor.
4. [The repository](../src/main/java/eu/smedberg/sensorledger/ReadingStore.java) attempts a parameterised insert. A [composite primary key](../src/main/resources/schema.sql) makes the database responsible for concurrent writers. Inserting first avoids the race between a separate existence check and write.

The insert runs in its own auto-commit transaction. On a duplicate key the repository reads the committed row and compares all fields. The application exposes no update or delete operation. The newest sample is the one with the highest sequence for that asset, even when timestamps drift or older samples arrive later. The source must retain its counter across reboots. Allocate a new identity before a reset or wrap.

## Contract

Use an `Authorization: Bearer <token>` header and `Content-Type: application/octet-stream` for PUT. A successful GET for the reference sample returns the following integer values.

```json
{
  "assetId": 42,
  "sequence": 7,
  "observedAtMs": 1797854400000,
  "temperatureCentiC": -1250,
  "vibrationUmPerS": 3120
}
```

| Status | Meaning | Caller action |
| --- | --- | --- |
| 201 or 204 | Committed or exact replay | Acknowledge the queued item |
| 400, 413 or 415 | Invalid frame, oversized body or unsupported media type | Inspect the encoder or request |
| 401 or 403 | Missing or invalid key, or insufficient permission | Check credential provisioning |
| 404 | No matching reading | Check asset and sequence |
| 409 | Existing key names different data | Keep both records for investigation |
| 422 | Path and binary identity disagree | Check the gateway mapping |
| Timeout or 5xx | Outcome unknown | Retain and retry the same identity later |

## Deployment boundaries

- **Trust.** Two environment-provided keys give separate capabilities across this single simulated fleet. They do not identify individual gateways. Provision per-device credentials, rotation and asset-level permissions before accepting external traffic. Terminate TLS at a controlled ingress with request, connection and rate limits. The demo binds to loopback.
- **Storage.** File-backed H2 with synchronous writes keeps the demo reproducible on one node. Place the working directory on a protected volume. Plan retention, capacity alarms, backups and recovery tests before retaining field data. Replication, failover and crash recovery during disk failure are outside the test suite.
- **Operations.** Test clock drift, packet loss, device reboot and power interruption with representative hardware. Define alerting for ingestion lag, missing sequences, conflicts and disk pressure. Latency and throughput on industrial hardware remain unmeasured.
- **Scope.** The protocol is a teaching example for condition data. It has no commands, alarms or safety interlocks.
