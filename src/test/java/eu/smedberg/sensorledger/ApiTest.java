package eu.smedberg.sensorledger;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

import static eu.smedberg.sensorledger.TestFrames.encode;
import static eu.smedberg.sensorledger.TestFrames.sample;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:integration")
class ApiTest {
    private static final String WRITER = randomKey();
    private static final String READER = randomKey();
    private static final JsonMapper JSON = new JsonMapper();
    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    @LocalServerPort
    int port;

    private static String randomKey() {
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
    }

    @DynamicPropertySource
    static void credentials(DynamicPropertyRegistry registry) {
        registry.add("LEDGER_INGEST_TOKEN", () -> WRITER);
        registry.add("LEDGER_READ_TOKEN", () -> READER);
    }

    @AfterAll
    static void closeClient() {
        CLIENT.close();
    }

    @Test
    void separatesReadersAndWriters() throws Exception {
        byte[] frame = encode(sample(11, 2, 3120));
        assertEquals(401, get("11/latest", null).statusCode());
        assertEquals(401, get("11/latest", randomKey()).statusCode());
        assertEquals(403, get("11/latest", WRITER).statusCode());
        assertEquals(403, put("11/2", frame, READER));
        assertEquals(401, put("11/2", frame, null));
        assertEquals(404, get("11/2", READER).statusCode());
    }

    @Test
    void failsClosedForReusedOrMissingKeys() {
        var policy = new AccessPolicy();
        assertThrows(IllegalStateException.class, () -> policy.tokens(WRITER, WRITER));
        assertThrows(IllegalStateException.class, () -> policy.tokens("", READER));
    }

    @Test
    void lostAcknowledgementCanBeRetriedWithoutOverwritingHistory() throws Exception {
        byte[] original = TestFrames.reference();
        assertEquals(201, put("42/7", original, WRITER));
        assertEquals(204, put("42/7", original, WRITER));
        var changed = new Reading(42, 7, 1_797_854_400_000L, -1100, 3120);
        assertEquals(409, put("42/7", encode(changed), WRITER));
        assertEquals(sample(42, 7, 3120), read("42/7"));
    }

    @Test
    void lateReadingCannotRollBackLatest() throws Exception {
        var current = sample(9, 20, 200);
        // The older sample arrives last and its sensor clock is ahead.
        var late = new Reading(9, 19, current.observedAtMs() + 1000, -1200, 190);
        assertEquals(201, put("9/20", encode(current), WRITER));
        assertEquals(201, put("9/19", encode(late), WRITER));
        assertEquals(current, read("9/latest"));
        assertEquals(late, read("9/19"));
    }

    @Test
    void twoAssetsCanUseTheSameSequence() throws Exception {
        var first = sample(17, 0, 0);
        var second = sample(18, 0, 65535);
        assertEquals(201, put("17/0", encode(first), WRITER));
        assertEquals(201, put("18/0", encode(second), WRITER));
        assertEquals(first, read("17/latest"));
        assertEquals(second, read("18/latest"));
    }

    @Test
    void distinguishesInvalidKeysFromMissingReadings() throws Exception {
        assertEquals(400, get("0/latest", READER).statusCode());
        assertEquals(400, get("4294967296/1", READER).statusCode());
        assertEquals(400, get("1/-1", READER).statusCode());
        assertEquals(400, put("1/4294967296", encode(sample(1, 0, 1)), WRITER));
        assertEquals(404, get("1/0", READER).statusCode());
    }

    @Test
    void unsignedMaximumSurvivesAFullRoundTrip() throws Exception {
        var largest = sample(0xffff_ffffL, 0xffff_ffffL, 65535);
        String path = "4294967295/4294967295";
        assertEquals(201, put(path, encode(largest), WRITER));
        assertEquals(largest, read(path));
        assertEquals(largest, read("4294967295/latest"));
    }

    @Test
    void concurrentReplaysHaveExactlyOneCreator() throws Exception {
        var gate = new CountDownLatch(1);
        var results = new ArrayList<Future<Integer>>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 16; i++) {
                results.add(workers.submit(() -> {
                    gate.await();
                    return put("21/1", encode(sample(21, 1, 3)), WRITER);
                }));
            }
            gate.countDown();
            var codes = new ArrayList<Integer>();
            for (var result : results) {
                codes.add(result.get(15, TimeUnit.SECONDS));
            }
            assertEquals(1, Collections.frequency(codes, 201));
            assertEquals(15, Collections.frequency(codes, 204));
        }
    }

    @Test
    void malformedOrMisdirectedInputNeverCreatesARow() throws Exception {
        assertEquals(400, put("13/2", new byte[27], WRITER));
        assertEquals(400, put("13/2", new byte[28], WRITER));
        assertEquals(422, put("13/2", encode(sample(13, 3, 0)), WRITER));
        var chunked = request("13/2", WRITER).header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[512])));
        assertEquals(413, send(chunked).statusCode());
        var wrongType = request("13/2", WRITER).header("Content-Type", "text/plain")
                .PUT(HttpRequest.BodyPublishers.ofString("sample"));
        assertEquals(415, send(wrongType).statusCode());
        assertEquals(404, get("13/latest", READER).statusCode());
    }

    private Reading read(String path) throws Exception {
        var response = get(path, READER);
        assertEquals(200, response.statusCode());
        return JSON.readValue(response.body(), Reading.class);
    }

    private HttpRequest.Builder request(String path, String token) {
        var uri = URI.create("http://127.0.0.1:" + port + "/v1/readings/" + path);
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10));
        return token == null ? request : request.header("Authorization", "Bearer " + token);
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        return send(request(path, token).GET());
    }

    private int put(String path, byte[] bytes, String token) throws Exception {
        return send(request(path, token).header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))).statusCode();
    }
}
