package com.astats.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import com.astats.budget.transfer.internal.ImportService;
import com.jayway.jsonpath.JsonPath;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

/** Logs, metrics and traces as in production (Step 4.1). Calls to the identity provider: SignInIT. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "management.server.port=0",
            "management.tracing.sampling.probability=1",
            "management.tracing.export.enabled=true",
            "management.tracing.export.otlp.enabled=false" // nobody listens
        })
@AutoConfigureTracing // otherwise Boot switches off in tests how trace ids are passed on
@Import({TestcontainersConfiguration.class, TestUsers.class, TestSessions.class, TestSpans.class})
@ActiveProfiles("test")
class ObservabilityIT {

    private static final String TRANSACTIONS = "/api/v1/transactions";
    private static final String NOTE = "Zahnarzt-Nachzahlung";
    private static final String CATEGORY = "Geheimkategorie";
    private static final String AMOUNT = "73519846";

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    BatchSpanProcessor spanProcessor;

    @Autowired
    MeterRegistry meters;

    @Autowired
    ImportService imports;

    @LocalManagementPort
    int managementPort;

    Browser alice;
    TestLog log;

    @BeforeEach
    void signIn() {
        alice = sessions.signInNewUser();
        TestSpans.reset(spanProcessor, spans);
        log = TestLog.open();
    }

    @AfterEach
    void closeLog() {
        log.close();
    }

    // --- logs ------------------------------------------------------------------------------------

    @Test
    @DisplayName("SEC-A09: no personal data, cookie, token or query string reaches the log")
    void redaction() throws Exception {
        String category = alice.send(
                        HttpMethod.POST,
                        "/api/v1/categories",
                        null,
                        json("{'kind':'expense','name':'" + CATEGORY + "','color':'#112233','icon':'tag'}"))
                .expect(201)
                .text("$.id");
        Reply created = createTransaction(category, NOTE);
        alice.send(HttpMethod.POST, TRANSACTIONS, null, "{\"note\":\"" + NOTE + "\",\"amountMinor\":" + AMOUNT + "x")
                .expect(400);
        createTransactionUnchecked(category, NOTE + "\\u0000").expect(400);
        alice.upload(
                        "/api/v1/imports",
                        NOTE + ".csv",
                        ("date,kind,amount,currency,category,note,id\nx," + NOTE + "," + AMOUNT + ",EUR," + CATEGORY
                                        + "," + NOTE + ",\n")
                                .getBytes(StandardCharsets.UTF_8))
                .expect(201);
        // The reader's exceptions quote what they couldn't read, and pass through an observed service.
        String file = Files.readString(Path.of("../test-data/export/v1.json"));
        for (String bad : List.of("\"" + NOTE + "\"", "\"" + AMOUNT + ",50\"", CATEGORY)) {
            alice.send(
                            HttpMethod.POST,
                            "/api/v1/account/restore?mode=merge",
                            null,
                            file.replaceFirst("\"sortOrder\": 0", "\"sortOrder\": " + bad))
                    .expect(400);
        }
        raw(
                "GET",
                "/login/oauth2/code/keycloak?code=one-time-code&state=secret-state",
                "authorization",
                "Bearer stolen");
        raw("GET", "/api/v1/info?currency=" + NOTE, "authorization", "Bearer stolen");

        // What PostgreSQL says about a broken constraint is the whole row, unless row-level security applies to it.
        Throwable violation = catchThrowable(() -> jdbc.sql("UPDATE users SET issuer = NULL WHERE id = ?")
                .param(alice.userId())
                .update());
        assertThat(violation).isNotNull();
        LoggerFactory.getLogger(ObservabilityIT.class).error("Unhandled exception", violation);

        assertThat(created.status()).isEqualTo(201);
        log.awaitRequest("/api/v1/info"); // the last request
        TestSpans.await(spans, span -> span.getName().equals("http get /api/v1/info"));
        TestSpans.flush(spanProcessor);
        SpanData reader = TestSpans.await(spans, span -> span.getName().equals("AccountFileReader#read"));
        assertThat(reader.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
        assertThat(reader.getEvents().toString()).contains("exception.type");
        assertThat(log.all())
                .contains("Unhandled exception", "violates not-null constraint", "Sign-in failed")
                .doesNotContain(
                        NOTE,
                        CATEGORY,
                        AMOUNT,
                        "@example.test",
                        alice.cookie(),
                        alice.sessionId(),
                        TestSessions.CSRF_TOKEN,
                        "Bearer",
                        "one-time-code",
                        "secret-state");
        assertThat(spans.getFinishedSpanItems().toString())
                .doesNotContain(NOTE, CATEGORY, AMOUNT, alice.cookie(), "Bearer", "one-time-code", "secret-state");
    }

    @Test
    @DisplayName("every request leaves one JSON line that leads to its user, its trace and the client's request id")
    void requestLog() {
        Reply reply = alice.send(HttpMethod.GET, TRANSACTIONS + "/" + UUID.randomUUID(), null, null)
                .expect(404);
        String requestId = reply.headers().getFirst("X-Request-Id");

        String line = log.awaitRequest(requestId);

        assertThat(JsonPath.<String>read(line, "$.message")).isEqualTo("GET /api/v1/transactions/{transactionId} 404");
        assertThat(JsonPath.<String>read(line, "$.request.id")).isEqualTo(requestId);
        assertThat(JsonPath.<String>read(line, "$.user.id"))
                .isEqualTo(alice.userId().toString());
        assertThat(JsonPath.<String>read(line, "$.http.request.method")).isEqualTo("GET");
        assertThat(JsonPath.<String>read(line, "$.http.route")).isEqualTo("/api/v1/transactions/{transactionId}");
        assertThat(JsonPath.<Integer>read(line, "$.http.response.status_code")).isEqualTo(404);
        assertThat(JsonPath.<Number>read(line, "$.event.duration").longValue()).isPositive();
        SpanData request = TestSpans.await(spans, span -> span.getKind() == SpanKind.SERVER);
        assertThat(JsonPath.<String>read(line, "$.trace.id")).isEqualTo(request.getTraceId());
        assertThat(JsonPath.<String>read(line, "$.span.id")).isEqualTo(request.getSpanId());
    }

    @Test
    @DisplayName("an export, which continues in another thread, is logged once, with its user")
    void asynchronousRequestLog() {
        Reply reply =
                alice.send(HttpMethod.GET, "/api/v1/account/export", null, null).expect(200);
        String requestId = reply.headers().getFirst("X-Request-Id");

        String line = log.awaitRequest(requestId);

        assertThat(JsonPath.<String>read(line, "$.user.id"))
                .isEqualTo(alice.userId().toString());
        assertThat(log.linesWith(requestId)).hasSize(1);
    }

    // --- traces ----------------------------------------------------------------------------------

    @Test
    @DisplayName("a trace leads from the request to the service and its SQL, without values")
    void trace() {
        alice.send(HttpMethod.POST, TRANSACTIONS + "/search", null, "{}").expect(200);

        SpanData request = TestSpans.await(spans, span -> span.getKind() == SpanKind.SERVER);
        SpanData service = TestSpans.await(spans, span -> span.getName().equals("TransactionService#list"));
        List<SpanData> queries = spans.getFinishedSpanItems().stream()
                .filter(span -> span.getParentSpanId().equals(service.getSpanId()))
                .toList();

        assertThat(request.getName()).isEqualTo("http post /api/v1/transactions/search");
        assertThat(service.getParentSpanId()).isEqualTo(request.getSpanId());
        assertThat(queries)
                .isNotEmpty()
                .allSatisfy(query -> assertThat(query.getTraceId()).isEqualTo(request.getTraceId()))
                .anySatisfy(
                        query -> assertThat(query.getAttributes().toString()).contains("FROM transactions"));
        assertThat(queries.toString()).doesNotContain(alice.userId().toString());
    }

    @Test
    @DisplayName("the trace of an export includes what its other thread does")
    void asynchronousTrace() {
        alice.send(HttpMethod.GET, "/api/v1/account/export", null, null).expect(200);

        SpanData request = TestSpans.await(spans, span -> span.getKind() == SpanKind.SERVER);
        SpanData service = TestSpans.await(spans, span -> span.getName().equals("AccountExport#write"));

        assertThat(service.getTraceId()).isEqualTo(request.getTraceId());
    }

    @Test
    @DisplayName("a client can't choose the trace id or switch recording off")
    void foreignTraceContext() throws Exception {
        String foreign = "0af7651916cd43dd8448eb211c80319c";

        for (String sampled : List.of("00", "01")) {
            TestSpans.reset(spanProcessor, spans);
            raw("GET", "/api/v1/info", "traceparent", "00-" + foreign + "-b7ad6b7169203331-" + sampled);

            SpanData request = TestSpans.await(spans, span -> span.getName().equals("http get /api/v1/info"));
            assertThat(request.getTraceId()).isNotEqualTo(foreign);
        }
    }

    @Test
    @DisplayName("health checks and scrapes are not traced")
    void managementRequests() throws Exception {
        send(managementPort, "GET", "/actuator/health", "x-test", "1");
        raw("GET", "/api/v1/info", "x-test", "1");

        TestSpans.await(spans, span -> span.getName().equals("http get /api/v1/info"));
        assertThat(spans.getFinishedSpanItems())
                .filteredOn(span -> span.getKind() == SpanKind.SERVER)
                .hasSize(1);
    }

    // --- metrics ---------------------------------------------------------------------------------

    @Test
    @DisplayName("requests are counted by route, never by what a client writes in the path or as the method")
    void boundedTags() throws Exception {
        UUID id = UUID.randomUUID();
        alice.send(HttpMethod.GET, TRANSACTIONS + "/" + id, null, null).expect(404);
        raw("GET", "/made-up/" + id, "x-test", "1");
        raw("MADEUP", "/api/v1/info", "x-test", "1");
        TestSpans.await(spans, span -> span.getName().equals("http madeup"));

        List<Meter.Id> requests = meters.getMeters().stream()
                .map(Meter::getId)
                .filter(meter -> meter.getName().equals("http.server.requests"))
                .toList();

        assertThat(requests).extracting(meter -> meter.getTag("uri")).contains("/api/v1/transactions/{transactionId}");
        assertThat(requests.toString()).doesNotContain(id.toString(), "made-up", "MADEUP");
    }

    @Test
    @DisplayName("imports are counted when they are committed, and a repeated request isn't counted again")
    void importMetrics() {
        double imported = importedRows("imported");
        double skipped = importedRows("skipped");
        long commits = meters.get("budget.import.duration")
                .tag("phase", "commit")
                .timer()
                .count();
        String id = alice.upload("/api/v1/imports", "a.csv", """
                        date,kind,amount,currency,category,note,id
                        2026-03-01,expense,1,EUR,Food,a,
                        2026-03-02,expense,2,EUR,Food,b,
                        2026-03-03,expense,3,EUR,No such category,c,
                        """.getBytes(StandardCharsets.UTF_8))
                .expect(201)
                .text("$.id");
        String options = json("{'skipDuplicates':true,'createMissingCategories':false}");

        alice.send(HttpMethod.POST, "/api/v1/imports/" + id + "/commit", null, options)
                .expect(200);
        alice.send(HttpMethod.POST, "/api/v1/imports/" + id + "/commit", null, options)
                .expect(409);

        assertThat(importedRows("imported") - imported).isEqualTo(2);
        assertThat(importedRows("skipped") - skipped).isEqualTo(1);
        assertThat(meters.get("budget.import.duration")
                                .tag("phase", "commit")
                                .timer()
                                .count()
                        - commits)
                .isEqualTo(1);
    }

    @Test
    @DisplayName("an import that is rolled back isn't counted")
    void rolledBackImport() {
        String id = alice.upload("/api/v1/imports", "a.csv", """
                        date,kind,amount,currency,category,note,id
                        2026-03-01,expense,1,EUR,Food,a,
                        """.getBytes(StandardCharsets.UTF_8))
                .expect(201)
                .text("$.id");
        double imported = importedRows("imported");
        long commits = meters.get("budget.import.duration")
                .tag("phase", "commit")
                .timer()
                .count();

        Throwable rolledBack = catchThrowable(() -> users.as(
                alice.userId(),
                () -> { // in one transaction
                    var options = new ImportService.Options(false, true);
                    throw new IllegalStateException(
                            imports.commit(UUID.fromString(id), options, null).imported() + " row");
                }));

        assertThat(rolledBack).hasMessage("1 row");
        assertThat(importedRows("imported")).isEqualTo(imported);
        assertThat(meters.get("budget.import.duration")
                        .tag("phase", "commit")
                        .timer()
                        .count())
                .isEqualTo(commits);
    }

    private double importedRows(String outcome) {
        return meters.get("budget.import.rows")
                .tag("outcome", outcome)
                .counter()
                .count();
    }

    // --- helpers ---------------------------------------------------------------------------------

    private Reply createTransaction(String category, String note) {
        return createTransactionUnchecked(category, note).expect(201);
    }

    private Reply createTransactionUnchecked(String category, String note) {
        return alice.send(
                HttpMethod.POST,
                TRANSACTIONS,
                null,
                json("{'kind':'expense','amountMinor':" + AMOUNT + ",'currency':'EUR','categoryId':'" + category
                        + "','date':'2026-01-31','note':'" + note + "'}"));
    }

    private static String json(String singleQuoted) {
        return singleQuoted.replace('\'', '"');
    }

    /** A request that the contract doesn't allow. */
    private void raw(String method, String path, String header, String value) throws Exception {
        send(alice.port(), method, path, header, value);
    }

    private void send(int port, String method, String path, String header, String value) throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            http.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                            .method(method, HttpRequest.BodyPublishers.noBody())
                            .header(header, value)
                            .header(HttpHeaders.COOKIE, TestSessions.SESSION_COOKIE + "=" + alice.cookie())
                            .build(),
                    BodyHandlers.discarding());
        }
    }
}
