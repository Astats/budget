package com.astats.budget.transaction.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.ApiTest;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import com.astats.budget.TestUsers;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;

/** SEC-A14: {@code Idempotency-Key} on {@code POST /transactions} (ADR 0011). */
@ApiTest
class IdempotencyIT {

    private static final String TRANSACTIONS = "/api/v1/transactions";

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    Browser alice;
    String key;

    @BeforeEach
    void signIn() {
        alice = sessions.signInNewUser();
        key = UUID.randomUUID().toString();
    }

    @Test
    @DisplayName("a retry gets the first response again, even after the transaction has changed")
    void retry() {
        Reply first = create(alice, key, 100).expect(201);
        String path = first.headers().getFirst(HttpHeaders.LOCATION);
        alice.send(HttpMethod.PATCH, path, "\"0\"", "{\"amountMinor\":7}").expect(200);
        alice.send(HttpMethod.DELETE, path, "\"1\"", null).expect(204);

        Reply retry = create(alice, key, 100).expect(201);

        assertThat(retry.body()).isEqualTo(first.body());
        assertThat(retry.headers().getFirst(HttpHeaders.LOCATION)).isEqualTo(path);
        assertThat(retry.headers().getETag()).isEqualTo("\"0\"");
        assertThat(count(alice)).isEqualTo(1);
    }

    @Test
    @DisplayName("the same content counts, not the same bytes")
    void differentSpelling() {
        String category = food(alice);
        Reply first = post(alice, key, body(category, 100)).expect(201);

        Reply retry = post(alice, key, """
                { "date": "2026-01-31", "note": "", "categoryId": "%s",
                  "currency": "EUR", "kind": "expense", "amountMinor": 100 }""".formatted(category)).expect(201);

        assertThat(retry.body()).isEqualTo(first.body());
    }

    @Test
    @DisplayName("the same key with other content is 422 and creates nothing")
    void reusedKey() {
        create(alice, key, 100).expect(201);

        create(alice, key, 101).expectProblem(422, "idempotency-key-reused");

        assertThat(count(alice)).isEqualTo(1);
    }

    @Test
    @DisplayName("without a key, or with another one, each request creates a transaction")
    void otherKeys() {
        create(alice, null, 100).expect(201);
        create(alice, null, 100).expect(201);
        create(alice, key, 100).expect(201);
        create(alice, UUID.randomUUID().toString(), 100).expect(201);

        assertThat(count(alice)).isEqualTo(4);
    }

    @Test
    @DisplayName("keys belong to one user: Bob neither sees nor blocks Alice's")
    void keysPerUser() {
        Browser bob = sessions.signInNewUser();
        Reply first = create(alice, key, 100).expect(201);

        Reply other = create(bob, key, 999).expect(201);

        assertThat(other.text("$.id")).isNotEqualTo(first.text("$.id"));
        assertThat(count(alice)).isEqualTo(1);
        assertThat(count(bob)).isEqualTo(1);
    }

    @Test
    @DisplayName("a failed request leaves no key behind, so it can be corrected and sent again")
    void failureIsNotStored() {
        String category = food(alice);
        post(alice, key, body(category, 100).replace("EUR", "ZZZ")).expectProblem(422, "unknown-currency");

        post(alice, key, body(category, 100)).expect(201);
    }

    @Test
    @DisplayName("of several simultaneous requests with the same key one creates; the others get its response")
    void simultaneousRetries() {
        String json = body(food(alice), 100);

        List<Reply> replies = TestSessions.simultaneously(i -> post(alice, key, json));

        assertThat(count(alice)).isEqualTo(1);
        assertThat(replies).allSatisfy(reply -> reply.expect(201));
        assertThat(replies)
                .extracting(Reply::body)
                .containsOnly(replies.getFirst().body());
    }

    @Test
    @DisplayName("409 while the first request with the key takes too long; its rollback frees the key")
    void firstRequestStillRunning() {
        String json = body(food(alice), 100);
        try {
            users.as(alice.userId(), () -> {
                insertKey(json);
                post(alice, key, json).expectProblem(409, "idempotency-in-progress");
                throw new RollBack();
            });
        } catch (RollBack expected) {
            // the first request failed
        }

        post(alice, key, json).expect(201);
        assertThat(count(alice)).isEqualTo(1);
    }

    @Test
    @DisplayName("after 24 hours a key is forgotten, and the user's next key removes it")
    void expiry() {
        create(alice, key, 100).expect(201);
        age("23 hours 59 minutes");
        create(alice, key, 101).expectProblem(422, "idempotency-key-reused");

        age("24 hours 1 minute");
        create(alice, UUID.randomUUID().toString(), 100).expect(201);

        assertThat(keys()).doesNotContain(key).hasSize(1);
        create(alice, key, 101).expect(201);
        assertThat(count(alice)).isEqualTo(3);
    }

    @Test
    @DisplayName("a key that isn't a UUID is 400")
    void malformedKey() {
        create(alice, "abc", 100).expectFieldError("Idempotency-Key", "invalid-type");
    }

    private static final class RollBack extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private Reply create(Browser user, String idempotencyKey, int amount) {
        return post(user, idempotencyKey, body(food(user), amount));
    }

    private static String body(String category, int amount) {
        return "{\"kind\":\"expense\",\"amountMinor\":%d,\"currency\":\"EUR\",\"categoryId\":\"%s\",\"date\":\"2026-01-31\"}"
                .formatted(amount, category);
    }

    private static Reply post(Browser user, String idempotencyKey, String json) {
        var request = user.request(HttpMethod.POST, TRANSACTIONS).contentType(MediaType.APPLICATION_JSON);
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        var result = request.body(json).exchange().expectBody(String.class).returnResult();
        return new Reply(
                result.getStatus().value(),
                result.getResponseHeaders(),
                Objects.requireNonNullElse(result.getResponseBody(), ""));
    }

    private static String food(Browser user) {
        return user.send(HttpMethod.GET, "/api/v1/categories", null, null)
                .texts("$.items[?(@.name == 'Food')].id")
                .getFirst();
    }

    private int count(Browser user) {
        return users.as(
                user.userId(),
                () -> jdbc.sql("SELECT count(*) FROM transactions")
                        .query(Integer.class)
                        .single());
    }

    private void insertKey(String json) {
        jdbc.sql("INSERT INTO idempotency_keys (user_id, key, request_hash) VALUES (?, ?, ?)")
                .params(alice.userId(), UUID.fromString(key), json)
                .update();
    }

    private void age(String interval) {
        users.as(
                alice.userId(),
                () -> jdbc.sql("UPDATE idempotency_keys SET created_at = now() - CAST(? AS interval)")
                        .param(interval)
                        .update());
    }

    private List<String> keys() {
        return users.as(
                alice.userId(),
                () -> jdbc.sql("SELECT key::text FROM idempotency_keys")
                        .query(String.class)
                        .list());
    }
}
