package io.github.technoflask.flowpay.payment.topup.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.temporal.client.WorkflowClient;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Temporal down when a Top-up starts: the client is told within its wait, though the SDK would
 * retry the call for a minute by itself.
 */
@Timeout(60)
class TemporalUnreachableTest {

    /** Nothing listens on port 1. */
    private static final String NOBODY = "127.0.0.1:1";

    private static final Duration WAIT = Duration.ofSeconds(1);

    private WorkflowServiceStubs service;
    private TemporalTopUpSaga saga;

    @BeforeEach
    void connectToNobody() {
        service =
                WorkflowServiceStubs.newServiceStubs(
                        WorkflowServiceStubsOptions.newBuilder().setTarget(NOBODY).build());
        WorkflowClient client = WorkflowClient.newInstance(service);
        saga =
                new TemporalTopUpSaga(
                        client,
                        new PaymentWindow(PaymentWindow.DEFAULT),
                        new DeadWorkflows(client));
    }

    @AfterEach
    void disconnect() {
        service.shutdownNow();
    }

    @Test
    void aStartIsUnavailableWithinItsWait() {
        TopUp topUp =
                TopUp.create(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "key-" + UUID.randomUUID(),
                        Money.parse("500.00", Currency.INR),
                        Instant.parse("2026-12-24T10:00:00Z"));
        long started = System.nanoTime();

        assertThatThrownBy(() -> saga.startOrAttach(topUp, WAIT))
                .isInstanceOf(TopUpSaga.UnavailableException.class);

        // Without the bound it is a minute, so this has room for a slow machine.
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(WAIT.multipliedBy(20));
    }
}
