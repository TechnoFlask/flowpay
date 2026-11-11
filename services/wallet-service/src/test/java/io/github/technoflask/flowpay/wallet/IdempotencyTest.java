package io.github.technoflask.flowpay.wallet;

import static io.github.technoflask.flowpay.wallet.jooq.tables.IdempotencyKey.IDEMPOTENCY_KEY;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Outbox.OUTBOX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.idempotency.Idempotent;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import io.github.technoflask.flowpay.platform.retention.RetentionPurge;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * #34's acceptance criteria against a real Postgres: {@code @Idempotent} endpoints of a test-only
 * controller, whose side effect is an outbox row in the same transaction. The endpoints count their
 * calls, so a replay that ran the method again shows.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // Pinned: the 503 test waits for it, the other concurrency tests must release within it.
        properties = "flowpay.idempotency.lock-timeout=2s")
@Import({IdempotencyTest.Endpoints.class, IdempotencyTest.TestClock.class})
class IdempotencyTest {

    private static final TestTokens tokens = new TestTokens();
    private static final String BASE = "/test/idempotency";

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private Endpoints endpoints;
    @Autowired private MutableClock clock;
    @Autowired private DSLContext dsl;
    @Autowired private ObjectMapper json;

    @Autowired
    @Qualifier("idempotencyKeyPurge")
    private RetentionPurge purge;

    private RestClient http;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        endpoints.reset();
        clock.reset();
    }

    @AfterEach
    void releaseSlowRequests() {
        endpoints.release().countDown();
    }

    @Test
    void aRetryReplaysTheStoredResponseWithoutRunningAgain() {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String body = "{\"amount\": 100.50, \"note\": \"rent\"}";

        Response first = post("/payments", customer, key, body);
        Response retry = post("/payments", customer, key, body);

        assertThat(first.status()).isEqualTo(201);
        assertThat(first.headers().getFirst("Idempotent-Replayed")).isNull();
        assertThat(retry.status()).isEqualTo(201);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(retry.headers().getLocation()).isEqualTo(first.headers().getLocation());
        assertThat(retry.headers().getContentType()).isEqualTo(first.headers().getContentType());
        assertThat(json.readTree(retry.body())).isEqualTo(json.readTree(first.body()));
        // Money is replayed exactly, never through a double.
        assertThat(first.body()).contains("\"amount\":100.50");
        assertThat(retry.body()).contains("\"amount\":100.50");
        assertThat(endpoints.calls()).isEqualTo(1);
        assertThat(sideEffects(customer)).isEqualTo(1);
    }

    @Test
    void theSameBodyWrittenDifferentlyIsStillARetry() {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        post("/payments", customer, key, "{\"amount\": 100.50, \"note\": \"rent\"}");
        Response retry =
                post("/payments", customer, key, "{ \"note\":\"rent\",\n \"amount\":1.0050e2 }");

        assertThat(retry.status()).isEqualTo(201);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(endpoints.calls()).isEqualTo(1);
    }

    @Test
    void theSameKeyWithAnotherBodyOrPathIsRejected() {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        post("/payments", customer, key, "{\"amount\": 100, \"note\": \"rent\"}");

        Response otherBody =
                post("/payments", customer, key, "{\"amount\": 101, \"note\": \"rent\"}");
        Response otherPath =
                post("/declined", customer, key, "{\"amount\": 100, \"note\": \"rent\"}");

        for (Response response : new Response[] {otherBody, otherPath}) {
            assertThat(response.status()).isEqualTo(422);
            assertThat(code(response)).isEqualTo("IDEMPOTENCY_KEY_REUSED");
            assertThat(response.headers().getContentType())
                    .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        }
        assertThat(endpoints.calls()).isEqualTo(1);
        assertThat(sideEffects(customer)).isEqualTo(1);
    }

    @Test
    void anotherCustomersKeyDoesNotCollide() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String body = "{\"amount\": 5, \"note\": \"tea\"}";

        Response fromAlice = post("/payments", alice, key, body);
        Response fromBob = post("/payments", bob, key, body);

        assertThat(fromAlice.status()).isEqualTo(201);
        assertThat(fromBob.status()).isEqualTo(201);
        assertThat(fromBob.headers().getFirst("Idempotent-Replayed")).isNull();
        assertThat(fromBob.headers().getLocation()).isNotEqualTo(fromAlice.headers().getLocation());
        assertThat(endpoints.calls()).isEqualTo(2);
        assertThat(sideEffects(alice)).isEqualTo(1);
        assertThat(sideEffects(bob)).isEqualTo(1);
    }

    @Test
    void aCommittedDeclineIsReplayedAsTheSameProblem() {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String body = "{\"amount\": 1000000, \"note\": \"car\"}";

        Response first = post("/declined", customer, key, body);
        Response retry = post("/declined", customer, key, body);

        assertThat(first.status()).isEqualTo(422);
        assertThat(retry.status()).isEqualTo(422);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(retry.headers().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        JsonNode problem = json.readTree(retry.body());
        assertThat(problem.get("code").asString()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(problem.get("type").asString())
                .isEqualTo("urn:flowpay:problem:INSUFFICIENT_FUNDS");
        assertThat(problem.get("detail").asString()).isEqualTo("Not enough money.");
        assertThat(problem.get("status").asInt()).isEqualTo(422);
        assertThat(endpoints.calls()).isEqualTo(1);
        assertThat(sideEffects(customer)).isEqualTo(1);
    }

    @Test
    void aFailureStoresNothingSoTheRetryRunsAfresh() {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String body = "{\"amount\": 1, \"note\": \"x\"}";

        Response first = post("/failing", customer, key, body);
        Response retry = post("/failing", customer, key, body);

        assertThat(first.status()).isEqualTo(500);
        assertThat(retry.status()).isEqualTo(500);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isNull();
        assertThat(endpoints.calls()).isEqualTo(2);
        assertThat(sideEffects(customer)).isZero();
        assertThat(keyRows(customer)).isZero();
    }

    @Test
    void aMissingOrMalformedKeyIsABadRequest() {
        UUID customer = UUID.randomUUID();
        String body = "{\"amount\": 1, \"note\": \"x\"}";

        Response missing = post("/payments", customer, null, body);
        Response spaced = post("/payments", customer, "has space", body);
        Response tooLong = post("/payments", customer, "k".repeat(256), body);
        Response longest = post("/payments", customer, "k".repeat(255), body);

        assertThat(missing.status()).isEqualTo(400);
        assertThat(code(missing)).isEqualTo("IDEMPOTENCY_KEY_MISSING");
        assertThat(spaced.status()).isEqualTo(400);
        assertThat(code(spaced)).isEqualTo("IDEMPOTENCY_KEY_INVALID");
        assertThat(tooLong.status()).isEqualTo(400);
        assertThat(code(tooLong)).isEqualTo("IDEMPOTENCY_KEY_INVALID");
        assertThat(longest.status()).isEqualTo(201);
        assertThat(endpoints.calls()).isEqualTo(1);
    }

    @Test
    void anInvalidBodyIsRejectedBeforeTheKeyIsClaimed() {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        Response invalid = post("/payments", customer, key, "{\"amount\": -1, \"note\": \"x\"}");
        Response fixed = post("/payments", customer, key, "{\"amount\": 1, \"note\": \"x\"}");

        assertThat(invalid.status()).isEqualTo(422);
        assertThat(code(invalid)).isEqualTo("VALIDATION_FAILED");
        assertThat(fixed.status()).isEqualTo(201);
        assertThat(fixed.headers().getFirst("Idempotent-Replayed")).isNull();
    }

    @Test
    void aBodylessEndpointIsReplayedToo() {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        Response first = post("/empty", customer, key, null);
        Response retry = post("/empty", customer, key, null);

        assertThat(first.status()).isEqualTo(204);
        assertThat(retry.status()).isEqualTo(204);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(retry.body()).isEmpty();
        assertThat(endpoints.calls()).isEqualTo(1);
    }

    @Test
    void anExpiredKeyIsANewRequestAndThePurgeRemovesIt() {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String body = "{\"amount\": 1, \"note\": \"x\"}";
        post("/payments", customer, key, body);

        clock.advance(Duration.ofHours(23));
        assertThat(post("/payments", customer, key, body).headers().getFirst("Idempotent-Replayed"))
                .isEqualTo("true");

        clock.advance(Duration.ofHours(1));
        Response afterExpiry = post("/payments", customer, key, body);
        assertThat(afterExpiry.status()).isEqualTo(201);
        assertThat(afterExpiry.headers().getFirst("Idempotent-Replayed")).isNull();
        assertThat(endpoints.calls()).isEqualTo(2);
        assertThat(keyRows(customer)).isEqualTo(1);

        // A different body is fine too once the key has expired.
        clock.advance(Duration.ofHours(25));
        assertThat(post("/payments", customer, key, "{\"amount\": 2, \"note\": \"y\"}").status())
                .isEqualTo(201);
        assertThat(endpoints.calls()).isEqualTo(3);

        clock.advance(Duration.ofHours(25));
        purge.purge();
        assertThat(keyRows(customer)).isZero();
    }

    @Test
    void aConcurrentDuplicateWaitsThenReplays() throws Exception {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String body = "{\"amount\": 7, \"note\": \"slow\"}";

        CompletableFuture<Response> first =
                CompletableFuture.supplyAsync(() -> post("/slow", customer, key, body));
        assertThat(endpoints.entered().await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Response> duplicate =
                CompletableFuture.supplyAsync(() -> post("/slow", customer, key, body));
        // The duplicate's INSERT is blocked on the first's uncommitted key.
        await().atMost(Duration.ofSeconds(10)).until(() -> lockWaits() >= 1);
        endpoints.release().countDown();

        Response firstResponse = first.get(10, TimeUnit.SECONDS);
        Response duplicateResponse = duplicate.get(10, TimeUnit.SECONDS);
        assertThat(firstResponse.status()).isEqualTo(201);
        assertThat(duplicateResponse.status()).isEqualTo(201);
        assertThat(duplicateResponse.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(duplicateResponse.headers().getLocation())
                .isEqualTo(firstResponse.headers().getLocation());
        assertThat(endpoints.calls()).isEqualTo(1);
        assertThat(sideEffects(customer)).isEqualTo(1);
    }

    @Test
    void aDuplicateWaitingPastTheLockTimeoutGetsA503() throws Exception {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String body = "{\"amount\": 7, \"note\": \"slow\"}";

        CompletableFuture<Response> first =
                CompletableFuture.supplyAsync(() -> post("/slow", customer, key, body));
        assertThat(endpoints.entered().await(10, TimeUnit.SECONDS)).isTrue();
        Response duplicate = post("/slow", customer, key, body);
        endpoints.release().countDown();

        assertThat(duplicate.status()).isEqualTo(503);
        assertThat(code(duplicate)).isEqualTo("TEMPORARILY_UNAVAILABLE");
        assertThat(duplicate.headers().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
        assertThat(first.get(10, TimeUnit.SECONDS).status()).isEqualTo(201);
        // The retry after the 503 gets the first's response.
        Response retry = post("/slow", customer, key, body);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(endpoints.calls()).isEqualTo(1);
    }

    @Test
    void aConcurrentDuplicateRunsAfreshIfTheFirstRollsBack() throws Exception {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String body = "{\"amount\": 7, \"note\": \"slow\"}";
        endpoints.failSlow(true);

        CompletableFuture<Response> first =
                CompletableFuture.supplyAsync(() -> post("/slow", customer, key, body));
        assertThat(endpoints.entered().await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Response> duplicate =
                CompletableFuture.supplyAsync(() -> post("/slow", customer, key, body));
        await().atMost(Duration.ofSeconds(10)).until(() -> lockWaits() >= 1);
        endpoints.failSlow(false);
        endpoints.release().countDown();

        assertThat(first.get(10, TimeUnit.SECONDS).status()).isEqualTo(500);
        Response duplicateResponse = duplicate.get(10, TimeUnit.SECONDS);
        assertThat(duplicateResponse.status()).isEqualTo(201);
        assertThat(duplicateResponse.headers().getFirst("Idempotent-Replayed")).isNull();
        assertThat(endpoints.calls()).isEqualTo(2);
        assertThat(sideEffects(customer)).isEqualTo(1);
    }

    @Test
    void theQueryStringIsPartOfTheRequest() {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String body = "{\"amount\": 1, \"note\": \"x\"}";
        post("/payments?source=app", customer, key, body);

        Response otherQuery = post("/payments?source=web", customer, key, body);
        Response sameQuery = post("/payments?source=app", customer, key, body);

        assertThat(otherQuery.status()).isEqualTo(422);
        assertThat(code(otherQuery)).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(sameQuery.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(endpoints.calls()).isEqualTo(1);
    }

    @Test
    void anEmptyKeyHeaderIsMissing() {
        Response empty =
                post("/payments", UUID.randomUUID(), "", "{\"amount\": 1, \"note\": \"x\"}");

        assertThat(empty.status()).isEqualTo(400);
        assertThat(code(empty)).isEqualTo("IDEMPOTENCY_KEY_MISSING");
        assertThat(endpoints.calls()).isZero();
    }

    @Test
    void withoutATokenNothingIsClaimed() {
        Response response =
                http.post()
                        .uri(BASE + "/payments")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"amount\": 1, \"note\": \"x\"}")
                        .exchange(
                                (req, res) ->
                                        new Response(
                                                res.getStatusCode().value(), res.getHeaders(), ""));

        assertThat(response.status()).isEqualTo(401);
        assertThat(endpoints.calls()).isZero();
    }

    @Test
    void aReturned5xxIsRolledBackAndNotStored() {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        Response first = post("/unavailable", customer, key, null);
        Response retry = post("/unavailable", customer, key, null);

        assertThat(first.status()).isEqualTo(503);
        assertThat(retry.status()).isEqualTo(503);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isNull();
        assertThat(endpoints.calls()).isEqualTo(2);
        assertThat(sideEffects(customer)).isZero();
        assertThat(keyRows(customer)).isZero();
    }

    /** An inner transaction failed and the controller swallowed it: success would be a lie. */
    @Test
    void aSuccessFromARolledBackTransactionIsA500() {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        Response response = post("/swallowed", customer, key, null);

        assertThat(response.status()).isEqualTo(500);
        assertThat(code(response)).isEqualTo("INTERNAL_ERROR");
        assertThat(sideEffects(customer)).isZero();
        assertThat(keyRows(customer)).isZero();
    }

    @Test
    void aConcurrentDuplicateWithAnotherBodyWaitsThenIsRejected() throws Exception {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        CompletableFuture<Response> first =
                CompletableFuture.supplyAsync(
                        () -> post("/slow", customer, key, "{\"amount\": 7, \"note\": \"a\"}"));
        assertThat(endpoints.entered().await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Response> other =
                CompletableFuture.supplyAsync(
                        () -> post("/slow", customer, key, "{\"amount\": 8, \"note\": \"b\"}"));
        await().atMost(Duration.ofSeconds(10)).until(() -> lockWaits() >= 1);
        endpoints.release().countDown();

        assertThat(first.get(10, TimeUnit.SECONDS).status()).isEqualTo(201);
        Response otherResponse = other.get(10, TimeUnit.SECONDS);
        assertThat(otherResponse.status()).isEqualTo(422);
        assertThat(code(otherResponse)).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(endpoints.calls()).isEqualTo(1);
    }

    private Response post(String path, UUID customer, String key, String body) {
        RestClient.RequestBodySpec request =
                http.post()
                        .uri(BASE + path)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(customer))
                        // Side effects are counted per Customer.
                        .header("X-Test-Customer", customer.toString());
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        return request.exchange(
                (req, res) ->
                        new Response(
                                res.getStatusCode().value(),
                                res.getHeaders(),
                                new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8)));
    }

    private String code(Response response) {
        return json.readTree(response.body()).get(Problems.CODE).asString();
    }

    private int sideEffects(UUID customer) {
        return dsl.fetchCount(OUTBOX, OUTBOX.AGGREGATE_ID.eq(customer));
    }

    private int keyRows(UUID customer) {
        return dsl.fetchCount(IDEMPOTENCY_KEY, IDEMPOTENCY_KEY.CUSTOMER_ID.eq(customer));
    }

    /** wallet_app sees its own sessions in pg_stat_activity. */
    private int lockWaits() {
        return dsl.fetchOne(
                        "SELECT count(*)::int FROM pg_stat_activity"
                                + " WHERE wait_event_type = 'Lock' AND wait_event = 'transactionid'"
                                + " AND datname = 'wallet' AND query ILIKE '%idempotency_key%'")
                .get(0, Integer.class);
    }

    record Response(int status, HttpHeaders headers, String body) {}

    record Payment(
            @jakarta.validation.constraints.Positive BigDecimal amount,
            @jakarta.validation.constraints.NotBlank String note) {}

    /** Test-only endpoints; the side effect is an outbox row keyed by the Customer. */
    @RestController
    @RequestMapping(BASE)
    static class Endpoints {

        private final Outbox outbox;
        private final TransactionTemplate transactions;
        final AtomicInteger calls = new AtomicInteger();
        volatile CountDownLatch entered = new CountDownLatch(1);
        volatile CountDownLatch release = new CountDownLatch(1);
        volatile boolean failSlow;

        Endpoints(Outbox outbox, PlatformTransactionManager transactionManager) {
            this.outbox = outbox;
            this.transactions = new TransactionTemplate(transactionManager);
        }

        // The test sees a CGLIB proxy, whose own fields are unset: it reads these through methods.
        int calls() {
            return calls.get();
        }

        CountDownLatch entered() {
            return entered;
        }

        CountDownLatch release() {
            return release;
        }

        void failSlow(boolean fail) {
            failSlow = fail;
        }

        void reset() {
            calls.set(0);
            entered = new CountDownLatch(1);
            release = new CountDownLatch(1);
            failSlow = false;
        }

        @Idempotent
        @PostMapping("/payments")
        ResponseEntity<Map<String, Object>> pay(
                @org.springframework.web.bind.annotation.RequestHeader("X-Test-Customer")
                        UUID customer,
                @jakarta.validation.Valid @RequestBody Payment payment) {
            UUID id = sideEffect(customer);
            return ResponseEntity.created(URI.create(BASE + "/payments/" + id))
                    .body(Map.of("id", id, "amount", payment.amount(), "note", payment.note()));
        }

        @Idempotent
        @PostMapping("/declined")
        ResponseEntity<ProblemDetail> declined(
                @org.springframework.web.bind.annotation.RequestHeader("X-Test-Customer")
                        UUID customer,
                @jakarta.validation.Valid @RequestBody Payment payment) {
            sideEffect(customer);
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                    .body(
                            Problems.of(
                                    HttpStatus.UNPROCESSABLE_CONTENT,
                                    "INSUFFICIENT_FUNDS",
                                    "Not enough money."));
        }

        @Idempotent
        @PostMapping("/failing")
        ResponseEntity<Void> failing(
                @org.springframework.web.bind.annotation.RequestHeader("X-Test-Customer")
                        UUID customer,
                @RequestBody Payment payment) {
            sideEffect(customer);
            throw new IllegalStateException("Failed after the side effect");
        }

        @Idempotent
        @PostMapping("/unavailable")
        ResponseEntity<Void> unavailable(
                @org.springframework.web.bind.annotation.RequestHeader("X-Test-Customer")
                        UUID customer) {
            sideEffect(customer);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }

        /** A joined "use case" fails and the caller hides it, leaving the transaction doomed. */
        @Idempotent
        @PostMapping("/swallowed")
        ResponseEntity<Void> swallowed(
                @org.springframework.web.bind.annotation.RequestHeader("X-Test-Customer")
                        UUID customer) {
            transactions.executeWithoutResult(
                    status -> {
                        sideEffect(customer);
                        status.setRollbackOnly();
                    });
            return ResponseEntity.status(HttpStatus.CREATED).build();
        }

        @Idempotent
        @PostMapping("/empty")
        ResponseEntity<Void> empty(
                @org.springframework.web.bind.annotation.RequestHeader("X-Test-Customer")
                        UUID customer) {
            sideEffect(customer);
            return ResponseEntity.noContent().build();
        }

        @Idempotent
        @PostMapping("/slow")
        ResponseEntity<Map<String, Object>> slow(
                @org.springframework.web.bind.annotation.RequestHeader("X-Test-Customer")
                        UUID customer,
                @RequestBody Payment payment)
                throws InterruptedException {
            UUID id = sideEffect(customer);
            boolean fail = failSlow;
            entered.countDown();
            release.await(10, TimeUnit.SECONDS);
            if (fail) {
                throw new IllegalStateException("Failed while a duplicate waits");
            }
            return ResponseEntity.created(URI.create(BASE + "/payments/" + id))
                    .body(Map.of("id", id));
        }

        /**
         * Needs the transaction the interceptor opened: Outbox.append refuses to run outside one.
         */
        private UUID sideEffect(UUID customer) {
            calls.incrementAndGet();
            return outbox.append(
                    new OutboxEvent(
                            "idempotencytest",
                            customer,
                            "flowpay.test.Paid",
                            1,
                            Map.of("customer", customer)));
        }
    }

    /** A Clock tests move forward; it replaces the service's UTC clock. */
    static final class MutableClock extends Clock {

        private volatile Instant now = Instant.now();

        void reset() {
            now = Instant.now();
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @TestConfiguration
    static class TestClock {

        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }
}
