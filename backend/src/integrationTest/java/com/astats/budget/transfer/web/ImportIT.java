package com.astats.budget.transfer.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.ApiTest;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import com.astats.budget.TestUsers;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.util.LinkedMultiValueMap;

/**
 * Imports over real HTTP, with the files in test-data/csv. How cells are read: CsvFileReaderTest. Another user's
 * import: ObjectLevelAuthorizationIT.
 */
@ApiTest
class ImportIT {

    private static final String IMPORTS = "/api/v1/imports";
    private static final String COLUMNS = "date,kind,amount,currency,category,note,id\n";
    private static final int MB = 1024 * 1024;

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    Browser alice;

    @BeforeEach
    void signIn() {
        alice = sessions.signInNewUser();
    }

    // --- upload ----------------------------------------------------------------------------------

    @Test
    @DisplayName("an upload is checked and shown, but nothing is imported yet")
    void preview() {
        Reply reply = upload("valid-basic").expect(201);

        String id = reply.text("$.id");
        assertThat(reply.headers().getFirst(HttpHeaders.LOCATION)).isEqualTo(IMPORTS + "/" + id);
        assertThat(reply.text("$.status")).isEqualTo("previewed");
        assertThat(reply.text("$.format")).isEqualTo("budget-cloud");
        assertThat(reply.text("$.fileName")).isEqualTo("valid-basic.csv");
        assertThat(counts(reply)).containsExactly(5, 0, 0, 0, 0, 0);
        assertThat(reply.texts("$.rows[*].category")).containsExactly("Salary", "Housing", "Food", "Food", "Transport");
        assertThat(reply.number("$.rows[4].amountMinor")).isEqualTo(2_125);
        assertThat(reply.texts("$.newCategories[*].name")).isEmpty();
        assertThat(get(id).expect(200).body()).isEqualTo(reply.body());
        assertThat(transactions(alice)).isZero();
    }

    @Test
    @DisplayName("shows all errors, also as a file, and the good rows")
    void errors() {
        Reply reply = upload("mixed-invalid-rows").expect(201);

        assertThat(counts(reply)).containsExactly(2, 0, 8, 9, 0, 0);
        assertThat(reply.texts("$.errors[?(@.row == 10)].code")).containsExactly("invalid", "zero");
        Reply file =
                send(HttpMethod.GET, reply.text("$.id") + "/errors.csv", null).expect(200);
        assertThat(file.body().split("\r\n"))
                .hasSize(10)
                .startsWith("\uFEFFrow,column,error", "3,date,invalid", "4,kind,invalid")
                .endsWith("9,id,invalid", "10,date,invalid", "10,amount,zero");
        assertThat(file.headers().getFirst(HttpHeaders.CONTENT_TYPE)).isEqualToIgnoringCase("text/csv;charset=UTF-8");
        assertThat(file.headers().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .matches("attachment; filename=\"budget-import-errors-\\d{4}-\\d{2}-\\d{2}\\.csv\"");
    }

    @Test
    @DisplayName("the preview has at most 50 rows and 100 errors; the counts and the file have all")
    void previewIsShort() {
        String good = IntStream.range(0, 60)
                .mapToObj(i -> "2026-03-01,expense,1,EUR,Food," + i + ",\n")
                .collect(Collectors.joining());
        Reply reply = upload(COLUMNS + good + "x,x,x,EUR,Food,,\n".repeat(50)).expect(201);

        assertThat(counts(reply)).containsExactly(60, 0, 50, 150, 0, 0);
        assertThat(reply.number("$.rows.length()")).isEqualTo(50);
        assertThat(reply.number("$.errors.length()")).isEqualTo(100);
        assertThat(send(HttpMethod.GET, reply.text("$.id") + "/errors.csv", null)
                        .body()
                        .split("\r\n"))
                .hasSize(151);
    }

    @DisplayName("SEC-W11: files that can't be read are refused and leave nothing behind")
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"empty, csv-empty", "header-only, csv-no-rows", "missing-columns, csv-missing-columns"})
    void unreadable(String name, String code) {
        upload(name).expectProblem(422, code);
        assertThat(jobs(alice)).isZero();
    }

    @Test
    @DisplayName("SEC-W11: 50,001 rows, bytes that aren't text and broken quotes are refused")
    void refusedContents() {
        upload(COLUMNS + "2026-03-01,expense,1,EUR,Food,,\n".repeat(50_001)).expectProblem(422, "csv-too-many-rows");
        alice.upload(IMPORTS, "photo.csv", new byte[] {
                    (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, (byte) 0xFF
                })
                .expectProblem(422, "csv-not-text");
        alice.upload(IMPORTS, "archive.csv", new byte[] {'P', 'K', 3, 4, 20, 0, 0, 8, 8, 0, (byte) 0xC5, '('})
                .expectProblem(422, "csv-not-text");
        upload("<!DOCTYPE html>\n<script>alert(1)</script>").expectProblem(422, "csv-missing-columns");
        upload(COLUMNS + "2026-03-01,\"open").expectProblem(422, "csv-malformed");
        assertThat(jobs(alice)).isZero();
    }

    @Test
    @DisplayName("SEC-W11: 100,000 columns are refused, a strange file name is only text")
    void strangeFiles() {
        upload(COLUMNS.strip() + ",".repeat(100_000) + "\n2026-03-01,expense,1,EUR,Food,,")
                .expectProblem(422, "csv-malformed");

        Reply reply = alice.upload(
                        IMPORTS,
                        "../<img src=x onerror=alert(1)>.csv",
                        (COLUMNS + "x").getBytes(StandardCharsets.UTF_8))
                .expect(201);
        assertThat(reply.text("$.fileName")).isEqualTo("<img src=x onerror=alert(1)>.csv");
        assertThat(reply.headers().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
    }

    @Test
    @DisplayName("SEC-W11: 5 MB are read, more is 413, also when it is much more")
    void size() {
        String row = "2026-03-01,expense,1,EUR,Food," + "x".repeat(490) + ",\n";
        String text = COLUMNS + row.repeat((5 * MB - COLUMNS.length()) / row.length());
        byte[] largest = (text + "\n".repeat(5 * MB - text.length())).getBytes(StandardCharsets.UTF_8);
        assertThat(largest).hasSize(5 * MB);

        alice.upload(IMPORTS, "largest.csv", largest).expect(201);

        alice.upload(IMPORTS, "large.csv", new byte[5 * MB + 1]).expectProblem(413, "payload-too-large");
        alice.upload(IMPORTS, "large.csv", new byte[6 * MB]).expectProblem(413, "payload-too-large");
    }

    @Test
    @DisplayName("a request without a file, or that isn't a form at all")
    void notAnUpload() {
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("other", "x");
        assertThat(alice.request(HttpMethod.POST, IMPORTS)
                        .contentType(MediaType.MULTIPART_FORM_DATA)
                        .body(form)
                        .exchange()
                        .expectStatus()
                        .isBadRequest()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .contains("\"field\":\"file\"", "\"code\":\"required\"");
        alice.send(HttpMethod.POST, IMPORTS, null, "{}").expectProblem(415, "unsupported-media-type");
        alice.request(HttpMethod.POST, IMPORTS)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body("no boundary")
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    @DisplayName("SEC-A15: the declared type and the name don't matter, only the content")
    @ParameterizedTest
    @CsvSource({"application/vnd.ms-excel, a.csv", "image/png, a.png", "text/html, a.html"})
    void declaredType(String type, String name) {
        byte[] content = (COLUMNS + "2026-03-01,expense,1,EUR,Food,,").getBytes(StandardCharsets.UTF_8);

        Reply reply =
                alice.upload(IMPORTS, name, MediaType.valueOf(type), content).expect(201);

        assertThat(counts(reply)).startsWith(1, 0, 0);
    }

    @Test
    @DisplayName("SEC-A15: whoever isn't signed in gets 401, and a CSRF token in the form doesn't count")
    void securityComesFirst() {
        sessions.anonymous().upload(IMPORTS, "large.csv", new byte[6 * MB]).expectProblem(401, "unauthenticated");

        var form = new LinkedMultiValueMap<String, Object>();
        form.add("_csrf", TestSessions.CSRF_TOKEN);
        String body = alice.requestWithoutCsrf(HttpMethod.POST, IMPORTS)
                .cookie("XSRF-TOKEN", TestSessions.CSRF_TOKEN)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(form)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(body).contains("invalid-csrf-token");
    }

    @Test
    @DisplayName("SEC-W01, SEC-W10: scripts and formulas are only text")
    void storedLiterally() {
        Reply formulas = upload("formula-injection").expect(201);
        assertThat(formulas.texts("$.rows[*].note"))
                .containsExactly("=HYPERLINK(\"http://example.invalid\",\"x\")", "+SUM(1)", "@cmd", "-1");
        commit(formulas).expect(200);
        assertThat(notes(alice)).contains("=HYPERLINK(\"http://example.invalid\",\"x\")", "+SUM(1)", "@cmd", "-1");

        Reply scripts = upload("xss-payloads").expect(201);
        assertThat(scripts.texts("$.newCategories[*].name")).contains("<script>window.xss=1</script>");
        commit(scripts, true, true).expect(200);
        assertThat(notes(alice)).contains("<script>window.xss=1</script>");
    }

    // --- commit ----------------------------------------------------------------------------------

    @Test
    @DisplayName("the commit makes transactions of the good rows, once")
    void commitOnce() {
        Reply job = upload("mixed-invalid-rows").expect(201);

        Reply result = commit(job).expect(200);

        assertThat(result.number("$.imported")).isEqualTo(2);
        assertThat(result.number("$.skippedDuplicates")).isZero();
        assertThat(result.number("$.skippedWithoutCategory")).isZero();
        assertThat(result.number("$.createdCategories")).isZero();
        assertThat(notes(alice)).containsExactlyInAnyOrder("ok 1", "ok 2");
        Reply after = get(job.text("$.id")).expect(200);
        assertThat(after.text("$.status")).isEqualTo("committed");
        assertThat(counts(after)).isEqualTo(counts(job));
        assertThat(after.texts("$.rows[*].note")).isEmpty();
        assertThat(after.texts("$.errors[*].code")).hasSize(9);
        commit(job).expectProblem(409, "import-already-committed");
        assertThat(transactions(alice)).isEqualTo(2);
        assertThat(audited()).isEqualTo(1);
    }

    @Test
    @DisplayName("SEC-A14: with a key, the repeated request gets the first result")
    void idempotent() {
        Reply job = upload("valid-basic").expect(201);
        String key = UUID.randomUUID().toString();
        Reply first = commit(job, true, false, key).expect(200);

        assertThat(commit(job, true, false, key).expect(200).body()).isEqualTo(first.body());
        commit(job, false, false, key).expectProblem(422, "idempotency-key-reused");
        assertThat(transactions(alice)).isEqualTo(5);
    }

    @Test
    @DisplayName("of simultaneous commits one wins, and the same file uploaded twice is imported once")
    void simultaneously() {
        Reply first = upload("duplicates-by-tuple").expect(201);
        Reply second = upload("duplicates-by-tuple").expect(201);
        assertThat(counts(second)).as("nothing is imported yet").startsWith(2, 0);

        List<Reply> replies = TestSessions.simultaneously(i -> commit(i % 2 == 0 ? first : second));

        assertThat(replies).extracting(Reply::status).containsExactlyInAnyOrder(200, 200, 409, 409, 409, 409);
        assertThat(replies.stream()
                        .filter(reply -> reply.status() == 200)
                        .map(reply -> reply.number("$.imported") + "/" + reply.number("$.skippedDuplicates")))
                .containsExactlyInAnyOrder("2/0", "0/2");
        assertThat(transactions(alice)).isEqualTo(2);
    }

    @Test
    @DisplayName("duplicates by value are skipped or imported again, as the user wants; deleted ones don't count")
    void duplicatesByValue() {
        commit(upload("duplicates-by-tuple").expect(201)).expect(200);

        Reply again = upload("duplicates-by-tuple").expect(201);
        assertThat(counts(again)).startsWith(0, 2);
        assertThat(again.body()).contains("\"duplicate\":true").doesNotContain("\"duplicate\":false");
        assertThat(commit(again).expect(200).number("$.skippedDuplicates")).isEqualTo(2);
        Reply both = upload("duplicates-by-tuple").expect(201);
        assertThat(commit(both, false, false).expect(200).number("$.imported")).isEqualTo(2);
        assertThat(transactions(alice)).isEqualTo(4);

        execute("UPDATE transactions SET deleted_at = now()");
        assertThat(counts(upload("duplicates-by-tuple").expect(201))).startsWith(2, 0);
    }

    @Test
    @DisplayName("duplicates by id are found even when changed or deleted, but only the user's own")
    void duplicatesById() {
        String file =
                COLUMNS + "2026-03-01,expense,10.00,EUR,Food,first,%s\n2026-03-02,expense,20.00,EUR,Food,second,%s\n";
        execute("""
                INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date, note, deleted_at)
                SELECT gen_random_uuid(), user_id, kind, 1, 'EUR', id, DATE '2020-01-01', n,
                    CASE n WHEN 'deleted' THEN now() END
                FROM categories, (VALUES ('changed'), ('deleted')) v (n) WHERE name = 'Food'""");
        String text = file.formatted(ids().toArray());

        assertThat(counts(upload(text).expect(201))).startsWith(0, 2);
        alice = sessions.signInNewUser();
        assertThat(counts(upload(text).expect(201))).startsWith(2, 0);
    }

    @Test
    @DisplayName("ids that the user doesn't have: the values decide, so a second import finds duplicates")
    void duplicatesWithUnknownIds() {
        String file = COLUMNS + """
                2026-03-01,expense,10.00,EUR,Food,first,0192f0c1-7a3b-7c3d-8e4f-0000000000a1
                2026-03-02,expense,20.00,EUR,Food,second,0192f0c1-7a3b-7c3d-8e4f-0000000000a2
                """;
        Reply first = upload(file).expect(201);
        Reply second = upload(file).expect(201);
        assertThat(counts(second)).startsWith(2, 0);
        commit(first).expect(200);

        assertThat(commit(second).expect(200).number("$.skippedDuplicates")).isEqualTo(2);
        assertThat(counts(upload(file).expect(201))).startsWith(0, 2);
        assertThat(counts(upload(file.replace("20.00", "20.01")).expect(201))).startsWith(1, 1);
        assertThat(transactions(alice)).isEqualTo(2);

        execute("UPDATE transactions SET deleted_at = now()");
        assertThat(counts(upload(file).expect(201))).startsWith(2, 0);
    }

    @Test
    @DisplayName("Monefy: everything is imported, equal rows too, and a second import finds only duplicates")
    void monefy() {
        Reply job = upload("monefy-basic").expect(201);
        assertThat(job.text("$.format")).isEqualTo("monefy");
        assertThat(counts(job)).startsWith(10, 0, 0, 0);
        assertThat(job.texts("$.newCategories[*]['kind','name']").toString())
                .contains("{\"kind\":\"expense\",\"name\":\"Pārtika\"}", "{\"kind\":\"expense\",\"name\":\"Gifts\"}");

        Reply result = commit(job, true, true).expect(200);

        assertThat(result.number("$.imported")).isEqualTo(10);
        assertThat(notes(alice)).contains("'t was good", "Žāvētas ķiršu ogas");
        Reply again = upload("monefy-basic").expect(201);
        assertThat(counts(again)).containsExactly(0, 10, 0, 0, 0, 0);
        assertThat(counts(upload("monefy-mixed-invalid-rows").expect(201))).startsWith(2, 0, 8, 9);
    }

    @Test
    @DisplayName("categories are found in any case; unknown ones are created once, or their rows skipped")
    void categories() {
        String file = COLUMNS + """
                2026-03-01,expense,1,EUR,FOOD,a,
                2026-03-01,expense,1,EUR,Ēdiens,b,
                2026-03-01,expense,1,EUR,ēdiens,c,
                2026-03-01,income,1,EUR,Food,d,
                """;
        Reply job = upload(file).expect(201);
        assertThat(counts(job)).containsExactly(4, 0, 0, 0, 3, 0);
        assertThat(job.texts("$.newCategories[*].name")).containsExactly("Ēdiens", "Food");

        Reply without = commit(job, true, false).expect(200);
        assertThat(without.number("$.imported")).isEqualTo(1);
        assertThat(without.number("$.skippedWithoutCategory")).isEqualTo(3);

        Reply with = commit(upload(file).expect(201), true, true).expect(200);
        assertThat(with.number("$.imported")).isEqualTo(3);
        assertThat(with.number("$.skippedDuplicates")).isEqualTo(1);
        assertThat(with.number("$.createdCategories")).isEqualTo(2);
        assertThat(strings("SELECT kind || ' ' || name FROM categories WHERE lower(name) IN ('food', 'ēdiens')"))
                .containsExactlyInAnyOrder("expense Food", "income Food", "expense Ēdiens");
    }

    @Test
    @DisplayName("more categories than a user can have: nothing is imported")
    void tooManyCategories() {
        String rows = IntStream.range(0, 201)
                .mapToObj(i -> "2026-03-01,expense,1,EUR,New " + i + ",,\n")
                .collect(Collectors.joining());
        Reply job = upload(COLUMNS + rows).expect(201);
        assertThat(job.texts("$.newCategories[*].name")).hasSize(200);
        List<String> before = strings("SELECT name FROM categories");

        commit(job, true, true).expectProblem(422, "too-many-categories");

        assertThat(strings("SELECT name FROM categories")).isEqualTo(before);
        assertThat(transactions(alice)).isZero();
        assertThat(get(job.text("$.id")).text("$.status")).isEqualTo("previewed");
    }

    @Test
    @DisplayName("a discarded or expired import is gone")
    void gone() {
        String discarded = upload("valid-basic").expect(201).text("$.id");
        send(HttpMethod.DELETE, discarded, null).expect(204);
        send(HttpMethod.DELETE, discarded, null).expectProblem(404, "not-found");
        assertThat(strings("SELECT outcome FROM import_rows")).isEmpty();

        Reply expired = upload("valid-basic").expect(201);
        execute("UPDATE import_jobs SET expires_at = now()");
        get(expired.text("$.id")).expectProblem(404, "not-found");
        commit(expired).expectProblem(404, "not-found");
        send(HttpMethod.GET, expired.text("$.id") + "/errors.csv", null).expectProblem(404, "not-found");
        assertThat(transactions(alice)).isZero();
    }

    // --- helpers ---------------------------------------------------------------------------------

    private Reply upload(String text) {
        if (text.indexOf('\n') < 0) {
            try {
                byte[] content = Files.readAllBytes(Path.of("..", "test-data", "csv", text + ".csv"));
                return alice.upload(IMPORTS, text + ".csv", content);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return alice.upload(IMPORTS, "test.csv", text.getBytes(StandardCharsets.UTF_8));
    }

    private Reply get(String id) {
        return send(HttpMethod.GET, id, null);
    }

    private Reply send(HttpMethod method, String path, String json) {
        return alice.send(method, IMPORTS + "/" + path, null, json);
    }

    private Reply commit(Reply job) {
        return commit(job, true, false);
    }

    private Reply commit(Reply job, boolean skipDuplicates, boolean createMissing) {
        return send(HttpMethod.POST, job.text("$.id") + "/commit", options(skipDuplicates, createMissing));
    }

    private Reply commit(Reply job, boolean skipDuplicates, boolean createMissing, String key) {
        var result = alice.request(HttpMethod.POST, IMPORTS + "/" + job.text("$.id") + "/commit")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .body(options(skipDuplicates, createMissing))
                .exchange()
                .expectBody(String.class)
                .returnResult();
        return new Reply(
                result.getStatus().value(),
                result.getResponseHeaders(),
                Objects.requireNonNullElse(result.getResponseBody(), ""));
    }

    private static String options(boolean skipDuplicates, boolean createMissing) {
        return "{\"skipDuplicates\":%s,\"createMissingCategories\":%s}".formatted(skipDuplicates, createMissing);
    }

    /** Valid, duplicate and invalid rows, errors, and the rows without a category. */
    private static List<Integer> counts(Reply job) {
        return List.of(
                job.number("$.summary.valid"),
                job.number("$.summary.duplicates"),
                job.number("$.summary.invalid"),
                job.number("$.summary.errors"),
                job.number("$.summary.validWithoutCategory"),
                job.number("$.summary.duplicatesWithoutCategory"));
    }

    private int transactions(Browser user) {
        return notes(user).size();
    }

    private List<String> notes(Browser user) {
        return users.as(
                user.userId(),
                () -> jdbc.sql("SELECT note FROM transactions")
                        .query(String.class)
                        .list());
    }

    private int jobs(Browser user) {
        return users.as(
                user.userId(),
                () -> jdbc.sql("SELECT count(*) FROM import_jobs")
                        .query(Integer.class)
                        .single());
    }

    private int audited() {
        return strings("SELECT event FROM audit_log WHERE event = 'IMPORT_COMMITTED'")
                .size();
    }

    private List<String> ids() {
        return strings("SELECT id::text FROM transactions");
    }

    private List<String> strings(String sql) {
        return users.as(alice.userId(), () -> jdbc.sql(sql).query(String.class).list());
    }

    private void execute(String sql) {
        users.as(alice.userId(), () -> jdbc.sql(sql).update());
    }
}
