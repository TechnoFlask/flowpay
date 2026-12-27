package io.github.technoflask.flowpay.payment.topup.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentSucceeded;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.FakePayments;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.FakeWallet;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.RecordingTopUps;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowFailedException;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.containers.GenericContainer;

/**
 * An operator's {@code recover}, against a real Temporal server: Reset is the server's own work,
 * and the in-process test server has none. The same fakes as {@link TopUpWorkflowTest}; time is
 * real here.
 */
@Timeout(120)
class TopUpRecoveryTest {

    private static final int FRONTEND = 7233;

    private static final GenericContainer<?> TEMPORAL =
            new GenericContainer<>("temporalio/temporal:1.8.2")
                    .withCommand("server", "start-dev", "--ip", "0.0.0.0")
                    .withExposedPorts(FRONTEND);

    private static final Duration WAIT = Duration.ofSeconds(10);

    private final FakeWallet wallet = new FakeWallet();
    private final FakePayments payments = new FakePayments(System::currentTimeMillis);
    private final RecordingTopUps topUps = new RecordingTopUps();

    private WorkflowServiceStubs service;
    private WorkflowClient client;
    private WorkerFactory workers;

    @BeforeAll
    static void startTemporal() {
        TEMPORAL.start();
    }

    @AfterAll
    static void stopTemporal() {
        TEMPORAL.stop();
    }

    @BeforeEach
    void startWorkers() {
        service =
                WorkflowServiceStubs.newServiceStubs(
                        WorkflowServiceStubsOptions.newBuilder()
                                .setTarget(
                                        TEMPORAL.getHost() + ":" + TEMPORAL.getMappedPort(FRONTEND))
                                .build());
        client = WorkflowClient.newInstance(service);
        workers = WorkerFactory.newInstance(client);
        Worker payment = workers.newWorker(TopUpWorkflow.TASK_QUEUE);
        payment.registerWorkflowImplementationTypes(TopUpWorkflowImpl.class);
        payment.registerActivitiesImplementations(payments, topUps);
        workers.newWorker(WalletActivities.TASK_QUEUE).registerActivitiesImplementations(wallet);
        workers.start();
    }

    @AfterEach
    void stopWorkers() {
        workers.shutdownNow();
        workers.awaitTermination(5, TimeUnit.SECONDS);
        service.shutdownNow();
    }

    /**
     * It died on a broken step. Fixed and recovered, it asks for that step again and carries on;
     * nothing before the step is done twice, and the payment it had heard of still counts.
     */
    @Test
    void aWorkflowThatFailedOnAStepCarriesOnFromIt() {
        topUps.broken.add("paid");
        TemporalTopUpSaga saga = saga(PaymentWindow.DEFAULT);
        TopUp topUp = topUp();
        saga.startOrAttach(topUp, WAIT);
        pay(topUp);
        assertThatThrownBy(() -> awaitClose(topUp)).isInstanceOf(WorkflowFailedException.class);

        topUps.broken.remove("paid");
        assertThat(saga.recover(topUp.id())).isTrue();
        awaitClose(topUp);

        assertThat(topUps.moves).containsExactly("awaitPayment " + pi(topUp), "paid", "funded");
        assertThat(payments.created).hasSize(1);
        assertThat(wallet.fundWallets).containsExactly(new FundWalletRequest(topUp.id()));
        // It ended by itself this time: nothing to recover.
        assertThat(saga.recover(topUp.id())).isFalse();
    }

    /** Not fixed yet: it dies on the same step again, and can be recovered again. */
    @Test
    void recoveringBeforeTheFixDiesOnTheSameStepAndCanBeRepeated() {
        topUps.broken.add("funded");
        TemporalTopUpSaga saga = saga(PaymentWindow.DEFAULT);
        TopUp topUp = topUp();
        saga.startOrAttach(topUp, WAIT);
        pay(topUp);
        assertThatThrownBy(() -> awaitClose(topUp)).isInstanceOf(WorkflowFailedException.class);

        assertThat(saga.recover(topUp.id())).isTrue();
        assertThatThrownBy(() -> awaitClose(topUp)).isInstanceOf(WorkflowFailedException.class);
        topUps.broken.remove("funded");
        assertThat(saga.recover(topUp.id())).isTrue();
        awaitClose(topUp);

        assertThat(topUps.moves).endsWith("paid", "funded");
        assertThat(wallet.fundWallets).hasSize(1);
    }

    /** Terminated by hand while the Customer could still pay: their payment still funds. */
    @Test
    void aTerminatedWorkflowHearsThePaymentAgain() {
        TemporalTopUpSaga saga = saga(PaymentWindow.DEFAULT);
        TopUp topUp = topUp();
        saga.startOrAttach(topUp, WAIT);
        client.newUntypedWorkflowStub(topUp.id().toString()).terminate("by mistake");

        assertThat(saga.recover(topUp.id())).isTrue();
        pay(topUp);
        awaitClose(topUp);

        assertThat(topUps.moves).endsWith("paid", "funded");
        assertThat(payments.created).hasSize(1);
    }

    /** The payment window that was running when it was terminated runs out in the new run. */
    @Test
    void aTerminatedWorkflowNobodyPaysIsCancelledAtTheEndOfItsWindow() {
        TemporalTopUpSaga saga = saga(Duration.ofSeconds(3));
        TopUp topUp = topUp();
        // Until it is terminated, the end of the window can't close it, however slow this machine.
        payments.broken.add("cancel");
        saga.startOrAttach(topUp, WAIT);
        client.newUntypedWorkflowStub(topUp.id().toString()).terminate("by mistake");
        payments.broken.remove("cancel");

        assertThat(saga.recover(topUp.id())).isTrue();
        awaitClose(topUp);

        assertThat(topUps.moves).last().isEqualTo("cancel");
        assertThat(wallet.cancelFundings).containsExactly(new CancelFundingRequest(topUp.id()));
    }

    /** Only a dead workflow is revived: one still running, or never started, is left alone. */
    @Test
    void aRunningOrUnknownWorkflowIsNotRecovered() {
        TemporalTopUpSaga saga = saga(PaymentWindow.DEFAULT);
        TopUp topUp = topUp();
        saga.startOrAttach(topUp, WAIT);

        assertThat(saga.recover(topUp.id())).isFalse();
        assertThat(saga.recover(UUID.randomUUID())).isFalse();
        assertThat(saga.clientSecret(topUp.id())).isNotNull();
    }

    private TemporalTopUpSaga saga(Duration window) {
        return new TemporalTopUpSaga(client, new PaymentWindow(window), new DeadWorkflows(client));
    }

    private void pay(TopUp topUp) {
        client.newWorkflowStub(TopUpWorkflow.class, topUp.id().toString())
                .paymentSucceeded(new PaymentSucceeded(pi(topUp)));
    }

    private void awaitClose(TopUp topUp) {
        client.newUntypedWorkflowStub(topUp.id().toString()).getResult(Void.class);
    }

    private static String pi(TopUp topUp) {
        return FakePayments.paymentIntentId(topUp.id());
    }

    private static TopUp topUp() {
        return TopUp.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "key-" + UUID.randomUUID(),
                Money.parse("500.00", Currency.INR),
                Instant.parse("2026-12-24T10:00:00Z"));
    }
}
