package io.github.technoflask.flowpay.wallet;

import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.idempotency.Idempotent;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@link IdempotencyTest}'s test-only {@link Idempotent} endpoints, one per outcome the interceptor
 * must handle. The side effect is an outbox row keyed by the Customer, in the interceptor's
 * transaction, and every call is counted, so a replay that ran the method again shows.
 *
 * <p>Hand-written constructor: it derives a {@code TransactionTemplate}.
 */
@RestController
@RequestMapping(IdempotencyTestEndpoints.BASE)
class IdempotencyTestEndpoints {

    static final String BASE = "/test/idempotency";

    /** Names the Customer whose side effects a test counts. */
    static final String CUSTOMER_HEADER = "X-Test-Customer";

    record Payment(@Positive BigDecimal amount, @NotBlank String note) {}

    private final Outbox outbox;
    private final TransactionTemplate transactions;
    final AtomicInteger calls = new AtomicInteger();
    volatile CountDownLatch entered = new CountDownLatch(1);
    volatile CountDownLatch release = new CountDownLatch(1);
    volatile boolean failSlow;

    IdempotencyTestEndpoints(Outbox outbox, PlatformTransactionManager transactionManager) {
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
            @RequestHeader(CUSTOMER_HEADER) UUID customer, @Valid @RequestBody Payment payment) {
        UUID id = sideEffect(customer);
        return ResponseEntity.created(URI.create(BASE + "/payments/" + id))
                .body(Map.of("id", id, "amount", payment.amount(), "note", payment.note()));
    }

    @Idempotent
    @PostMapping("/declined")
    ResponseEntity<ProblemDetail> declined(
            @RequestHeader(CUSTOMER_HEADER) UUID customer, @Valid @RequestBody Payment payment) {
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
            @RequestHeader(CUSTOMER_HEADER) UUID customer, @RequestBody Payment payment) {
        sideEffect(customer);
        throw new IllegalStateException("Failed after the side effect");
    }

    @Idempotent
    @PostMapping("/unavailable")
    ResponseEntity<Void> unavailable(@RequestHeader(CUSTOMER_HEADER) UUID customer) {
        sideEffect(customer);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    /** A joined "use case" fails and the caller hides it, leaving the transaction doomed. */
    @Idempotent
    @PostMapping("/swallowed")
    ResponseEntity<Void> swallowed(@RequestHeader(CUSTOMER_HEADER) UUID customer) {
        transactions.executeWithoutResult(
                status -> {
                    sideEffect(customer);
                    status.setRollbackOnly();
                });
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    @Idempotent
    @PostMapping("/empty")
    ResponseEntity<Void> empty(@RequestHeader(CUSTOMER_HEADER) UUID customer) {
        sideEffect(customer);
        return ResponseEntity.noContent().build();
    }

    @Idempotent
    @PostMapping("/slow")
    ResponseEntity<Map<String, Object>> slow(
            @RequestHeader(CUSTOMER_HEADER) UUID customer, @RequestBody Payment payment)
            throws InterruptedException {
        UUID id = sideEffect(customer);
        boolean fail = failSlow;
        entered.countDown();
        release.await(10, TimeUnit.SECONDS);
        if (fail) {
            throw new IllegalStateException("Failed while a duplicate waits");
        }
        return ResponseEntity.created(URI.create(BASE + "/payments/" + id)).body(Map.of("id", id));
    }

    /** Needs the transaction the interceptor opened: Outbox.append refuses to run outside one. */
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
