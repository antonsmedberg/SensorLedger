package eu.smedberg.sensorledger;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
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

import static eu.smedberg.sensorledger.ReadingTest.encode;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:h2:mem:integration")
class ApiTest {
    private static final String WRITER = randomKey();
    private static final String READER = randomKey();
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
        byte[] frame = encode(11, 2, 3120);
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
        byte[] sample = HexFormat.of().parseHex(ReadingTest.VECTOR);
        assertEquals(201, put("42/7", sample, WRITER));
        assertEquals(204, put("42/7", sample, WRITER));
        assertEquals(409, put("42/7", encode(42, 7, 1), WRITER));
        var stored = get("42/7", READER);
        assertEquals(200, stored.statusCode());
        assertTrue(stored.body().contains("\"vibrationUmPerS\":3120"));
        assertTrue(stored.body().contains("\"temperatureCentiC\":-1250"));
    }

    @Test
    void lateReadingCannotRollBackLatest() throws Exception {
        assertEquals(201, put("9/20", encode(9, 20, 200), WRITER));
        assertEquals(201, put("9/19", encode(9, 19, 190), WRITER));
        assertTrue(get("9/latest", READER).body().contains("\"sequence\":20"));
        assertEquals(200, get("9/19", READER).statusCode());
    }

    @Test
    void concurrentReplaysHaveExactlyOneCreator() throws Exception {
        var gate = new CountDownLatch(1);
        var results = new ArrayList<Future<Integer>>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 16; i++) {
                results.add(workers.submit(() -> {
                    gate.await();
                    return put("21/1", encode(21, 1, 3), WRITER);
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
        assertEquals(422, put("13/2", encode(13, 3, 0), WRITER));
        var chunked = request("13/2", WRITER).header("Content-Type", "application/octet-stream")
                .PUT(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[512])));
        assertEquals(413, send(chunked).statusCode());
        var wrongType = request("13/2", WRITER).header("Content-Type", "text/plain")
                .PUT(HttpRequest.BodyPublishers.ofString("sample"));
        assertEquals(415, send(wrongType).statusCode());
        assertEquals(404, get("13/latest", READER).statusCode());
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
