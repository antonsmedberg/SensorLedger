# SensorLedger

[![Verify](https://github.com/antonsmedberg/SensorLedger/actions/workflows/verify.yml/badge.svg)](https://github.com/antonsmedberg/SensorLedger/actions/workflows/verify.yml)

SensorLedger is the Java API for [MineRelay](https://github.com/antonsmedberg/MineRelay). I built it with Spring Boot to store temperature and vibration readings from a simulated mine conveyor.

If the connection drops just after the database saves a reading, the gateway misses the reply and sends the reading again. I wanted that retry to succeed without creating a second row.

For conveyor 42, sample 7, all three requests go to `PUT /v1/readings/42/7`.

| Request | Response |
| --- | --- |
| First reading at −12.50 °C | 201 Created |
| Same reading again | 204 No Content |
| Changed to −11.00 °C | 409 Conflict |

After all three requests, the database still holds one row at **−12.50 °C**.

I use the asset ID and sample number as the [primary key](src/main/resources/schema.sql). Two requests can arrive at the same time, so I let the database decide which insert succeeds. [ReadingStore](src/main/java/eu/smedberg/sensorledger/ReadingStore.java) compares the other request with the saved row.

## Try the API

With JDK 25 installed, run this from the repository root.

```sh
./mvnw clean verify
```

The [HTTP tests](src/test/java/eu/smedberg/sensorledger/ApiTest.java) start Spring Boot on a temporary port. One test sends the same reading 16 times in parallel and checks for one creation and 15 acknowledgements. Another checks that an older sample arriving late can’t replace the latest one, even if its clock is ahead.

## Run the system

To try the Kotlin gateway and Java API together, clone both projects into the same directory. You’ll also need Bash, a C17 compiler with UBSan, curl, jq and OpenSSL.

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

The [demo](scripts/run-pair.sh) runs locally with disposable keys and a temporary database. It takes the server offline, reconnects the gateway, restarts the server and sends sample 7 again.

[Run the API locally](docs/design.md#run-locally) · [Request format and responses](docs/design.md#contract) · [Tested builds](https://github.com/antonsmedberg/SensorLedger/actions/workflows/verify.yml)
