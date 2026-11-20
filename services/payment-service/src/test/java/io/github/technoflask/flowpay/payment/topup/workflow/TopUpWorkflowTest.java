package io.github.technoflask.flowpay.payment.topup.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.AwaitingPayment;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.Refused;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.StartAnswer;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.StillWorking;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentSucceeded;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowFailedException;
import io.temporal.failure.ApplicationFailure;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The top-up workflow on Temporal's in-process test server (S-19), driven through {@link
 * TemporalTopUpSaga} as the request handler drives it. wallet-service, Stripe and the Top-up row
 * are fakes that record what reached them; the workflow, its signal, Update and Query are real.
 */
class TopUpWorkflowTest {

    private static final Duration WAIT = Duration.ofSeconds(10);

    private TestWorkflowEnvironment temporal;
    private WorkflowClient client;
    private TemporalTopUpSaga saga;
    private FakeWallet wallet;
    private FakePayments payments;
    private RecordingTopUps topUps;

    @BeforeEach
    void startTemporal() {
        temporal = TestWorkflowEnvironment.newInstance();
        wallet = new FakeWallet();
        payments = new FakePayments();
        topUps = new RecordingTopUps();
        Worker payment = temporal.newWorker(TopUpWorkflow.TASK_QUEUE);
        payment.registerWorkflowImplementationTypes(TopUpWorkflowImpl.class);
        payment.registerActivitiesImplementations(payments, topUps);
        temporal.newWorker(WalletActivities.TASK_QUEUE).registerActivitiesImplementations(wallet);
        temporal.start();
        client = temporal.getWorkflowClient();
        saga = new TemporalTopUpSaga(client);
    }

    @AfterEach
    void stopTemporal() {
        temporal.close();
    }

    @Test
    void opensTheFundingThenHandsBackTheClientSecret() {
        TopUp topUp = topUp("500.00");

        StartAnswer answer = saga.startOrAttach(topUp, WAIT);

        String pi = FakePayments.paymentIntentId(topUp.id());
        assertThat(answer).isEqualTo(new AwaitingPayment(FakePayments.secretOf(pi)));
        assertThat(wallet.openFundings)
                .containsExactly(
                        new OpenFundingRequest(topUp.id(), topUp.customerId(), "500.00", "INR"));
        assertThat(topUps.moves).containsExactly("awaitPayment " + pi);
        assertThat(saga.clientSecret(topUp.id())).isEqualTo(FakePayments.secretOf(pi));
    }

    @Test
    void aPaidTopUpFundsTheWallet() {
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);
        String pi = FakePayments.paymentIntentId(topUp.id());

        workflow(topUp).paymentSucceeded(new PaymentSucceeded(pi));
        awaitClose(topUp);

        assertThat(wallet.fundWallets).containsExactly(new FundWalletRequest(topUp.id()));
        assertThat(topUps.moves).containsExactly("awaitPayment " + pi, "paid", "funded");
        // Paid: there is nothing left to confirm.
        assertThat(saga.clientSecret(topUp.id())).isNull();
    }

    /** The same request twice: one workflow, one PaymentIntent, the same secret (S-19.2). */
    @Test
    void aRepeatAttachesToTheRunningWorkflow() {
        TopUp topUp = topUp("500.00");

        StartAnswer first = saga.startOrAttach(topUp, WAIT);
        StartAnswer second = saga.startOrAttach(topUp, WAIT);

        assertThat(second).isEqualTo(first);
        assertThat(payments.created).hasSize(1);
        assertThat(wallet.openFundings).hasSize(1);
    }

    @Test
    void aRefusedOpenFundingEndsItBeforeAnyPaymentIntent() {
        wallet.openFundingResult = OpenFundingResult.declined("WALLET_NOT_OPEN");
        TopUp topUp = topUp("500.00");

        StartAnswer answer = saga.startOrAttach(topUp, WAIT);
        awaitClose(topUp);

        assertThat(answer).isEqualTo(new Refused("WALLET_NOT_OPEN"));
        assertThat(topUps.moves).containsExactly("refuse WALLET_NOT_OPEN");
        assertThat(payments.created).isEmpty();
        assertThat(wallet.fundWallets).isEmpty();
    }

    /** A closed workflow is never started again; the caller answers from the row. */
    @Test
    void aClosedWorkflowIsNotStartedAgain() {
        wallet.openFundingResult = OpenFundingResult.declined("WALLET_NOT_OPEN");
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);
        awaitClose(topUp);

        StartAnswer again = saga.startOrAttach(topUp, WAIT);

        assertThat(again).isEqualTo(new StillWorking());
        assertThat(wallet.openFundings).hasSize(1);
    }

    @Test
    void anAnswerSlowerThanTheWaitIsStillWorking() throws InterruptedException {
        wallet.openFundingGate = new CountDownLatch(1);
        TopUp topUp = topUp("500.00");

        StartAnswer answer = saga.startOrAttach(topUp, Duration.ofMillis(300));

        assertThat(answer).isEqualTo(new StillWorking());
        // The workflow carries on: once wallet-service answers, the secret is there.
        wallet.openFundingGate.countDown();
        assertThat(saga.startOrAttach(topUp, WAIT)).isInstanceOf(AwaitingPayment.class);
    }

    /** Signals for another PaymentIntent are ignored; a repeated one changes nothing (S-19.7). */
    @Test
    void onlyItsOwnPaymentCountsAndOnlyOnce() {
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);
        String pi = FakePayments.paymentIntentId(topUp.id());
        TopUpWorkflow workflow = workflow(topUp);

        workflow.paymentSucceeded(new PaymentSucceeded("pi_someoneElses"));
        assertThat(saga.clientSecret(topUp.id())).isNotNull();

        workflow.paymentSucceeded(new PaymentSucceeded(pi));
        workflow.paymentSucceeded(new PaymentSucceeded(pi));
        awaitClose(topUp);

        assertThat(wallet.fundWallets).hasSize(1);
        assertThat(topUps.moves).containsExactly("awaitPayment " + pi, "paid", "funded");
    }

    /** #53 adds the refund; until then a charged card with a declined Funding fails loudly. */
    @Test
    void aFundingDeclinedAfterPaymentFailsTheWorkflow() {
        wallet.fundWalletResult = FundWalletResult.declined("WALLET_NOT_OPEN");
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);

        workflow(topUp)
                .paymentSucceeded(new PaymentSucceeded(FakePayments.paymentIntentId(topUp.id())));

        assertThatThrownBy(() -> awaitClose(topUp))
                .isInstanceOf(WorkflowFailedException.class)
                .cause()
                .isInstanceOfSatisfying(
                        ApplicationFailure.class,
                        failure ->
                                assertThat(failure.getType())
                                        .isEqualTo(
                                                TopUpWorkflowImpl.FUNDING_DECLINED_AFTER_PAYMENT));
        assertThat(topUps.moves).doesNotContain("funded");
    }

    private TopUpWorkflow workflow(TopUp topUp) {
        return client.newWorkflowStub(TopUpWorkflow.class, topUp.id().toString());
    }

    private void awaitClose(TopUp topUp) {
        client.newUntypedWorkflowStub(topUp.id().toString()).getResult(Void.class);
    }

    private static TopUp topUp(String amount) {
        return TopUp.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "key-" + UUID.randomUUID(),
                Money.parse(amount, Currency.INR),
                Instant.parse("2026-11-20T10:00:00Z"));
    }

    /** wallet-service's activities, answering as configured. */
    static class FakeWallet implements WalletActivities {

        final List<OpenFundingRequest> openFundings = new CopyOnWriteArrayList<>();
        final List<FundWalletRequest> fundWallets = new CopyOnWriteArrayList<>();
        volatile OpenFundingResult openFundingResult = OpenFundingResult.opened();
        volatile FundWalletResult fundWalletResult = FundWalletResult.completed();
        volatile CountDownLatch openFundingGate = new CountDownLatch(0);

        @Override
        public OpenFundingResult openFunding(OpenFundingRequest request) {
            try {
                openFundingGate.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (openFundings.stream().noneMatch(request::equals)) {
                openFundings.add(request);
            }
            return openFundingResult;
        }

        @Override
        public FundWalletResult fundWallet(FundWalletRequest request) {
            fundWallets.add(request);
            return fundWalletResult;
        }

        @Override
        public CancelFundingResult cancelFunding(CancelFundingRequest request) {
            throw new UnsupportedOperationException("not in #51");
        }
    }

    /** Stripe: one PaymentIntent per top-up id, like Stripe's idempotency key. */
    static class FakePayments implements PaymentActivities {

        final List<UUID> created = new CopyOnWriteArrayList<>();

        static String paymentIntentId(UUID topUpId) {
            return "pi_" + topUpId.toString().replace("-", "");
        }

        static String secretOf(String paymentIntentId) {
            return paymentIntentId + "_secret_test";
        }

        @Override
        public PaymentIntent createPaymentIntent(UUID topUpId, String amount, String currency) {
            created.add(topUpId);
            String id = paymentIntentId(topUpId);
            return new PaymentIntent(id, secretOf(id));
        }
    }

    /** The Top-up row's moves, in order. */
    static class RecordingTopUps implements TopUpActivities {

        final List<String> moves = new CopyOnWriteArrayList<>();

        @Override
        public void refuse(UUID topUpId, String reason) {
            moves.add("refuse " + reason);
        }

        @Override
        public void awaitPayment(UUID topUpId, String paymentIntentId) {
            moves.add("awaitPayment " + paymentIntentId);
        }

        @Override
        public void paid(UUID topUpId) {
            moves.add("paid");
        }

        @Override
        public void funded(UUID topUpId) {
            moves.add("funded");
        }
    }
}
