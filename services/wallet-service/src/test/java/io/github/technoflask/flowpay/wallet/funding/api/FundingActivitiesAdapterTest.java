package io.github.technoflask.flowpay.wallet.funding.api;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import io.temporal.activity.ActivityOptions;
import io.temporal.client.WorkflowOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.WorkerFactory;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The implementer's half of the wallet activity contract (S-17.8): a workflow calls the real
 * adapter, backed by the real use cases and Postgres, through Temporal, so every argument, answer
 * and failure type survives Temporal's serialization. payment-service's {@code
 * WalletActivitiesContractTest} is the caller's half.
 *
 * <p>The adapter is registered on a Temporal test environment of this test's own, next to a
 * test-only workflow; the Spring context's worker is checked separately for its registration. The
 * workflow keeps Temporal's default retry policy, so a failure reaches it only if the adapter made
 * it non-retryable; one thrown as retryable would retry until the run times out and fail the test.
 */
@SpringBootTest
class FundingActivitiesAdapterTest {

    private static final String CALLER_QUEUE = "wallet-adapter-test";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private FundingActivitiesAdapter adapter;
    @Autowired private WorkerFactory springWorkers;
    @Autowired private FundingRepository fundings;
    @Autowired private Ledger ledger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;

    private TestWorkflowEnvironment temporal;
    private Wallet wallet;

    @BeforeEach
    void setUp() {
        temporal = TestWorkflowEnvironment.newInstance();
        temporal.newWorker(CALLER_QUEUE)
                .registerWorkflowImplementationTypes(CallerWorkflowImpl.class);
        temporal.newWorker(WalletActivities.TASK_QUEUE).registerActivitiesImplementations(adapter);
        temporal.start();
        wallet = TestWallets.provision(provision, tx);
    }

    @AfterEach
    void tearDown() {
        temporal.close();
    }

    /** I-19.3: the starter discovered the adapter, so wallet-service polls queue {@code wallet}. */
    @Test
    void theServiceRegistersTheAdapterOnTheWalletQueue() {
        assertThat(springWorkers.getWorker(WalletActivities.TASK_QUEUE)).isNotNull();
    }

    /**
     * Acceptance criterion 1: a top-up opened and funded twice, as Temporal retries do, gets the
     * same answers and moves the money once.
     */
    @Test
    void aRetriedTopUpGetsTheSameAnswersAndMovesTheMoneyOnce() {
        UUID topUp = UuidV7.generate();
        Call open = Call.open(topUp, wallet.customerId(), "500.00", "INR");
        Call fund = Call.fund(topUp);

        assertThat(run(open, fund, open, fund))
                .containsExactly("OPENED", "COMPLETED", "OPENED", "COMPLETED");
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("500"));
    }

    @Test
    void aDeclineReturnsItsCode() {
        assertThat(run(Call.open(UuidV7.generate(), wallet.customerId(), "50000.01", "INR")))
                .containsExactly("DECLINED:WALLET_FUNDING_MAXIMUM_EXCEEDED");
    }

    /** I-20.8: declined before the card is charged; nothing is stored. */
    @Test
    void aCustomerWithNoWalletIsDeclinedAndNothingIsStored() {
        UUID topUp = UuidV7.generate();

        assertThat(run(Call.open(topUp, UuidV7.generate(), "100", "INR")))
                .containsExactly("DECLINED:WALLET_NOT_PROVISIONED");
        assertThat(fundings.find(topUp)).isEmpty();
    }

    @Test
    void aCancelReleasesThePendingFundingAndAFundAfterItIsDeclined() {
        UUID topUp = UuidV7.generate();

        assertThat(
                        run(
                                Call.open(topUp, wallet.customerId(), "100", "INR"),
                                Call.cancel(topUp),
                                Call.cancel(topUp),
                                Call.fund(topUp)))
                .containsExactly(
                        "OPENED", "CANCELLED", "CANCELLED", "DECLINED:WALLET_FUNDING_CANCELLED");
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("0"));
    }

    @Test
    void cancellingACompletedFundingReturnsCompleted() {
        UUID topUp = UuidV7.generate();

        assertThat(
                        run(
                                Call.open(topUp, wallet.customerId(), "100", "INR"),
                                Call.fund(topUp),
                                Call.cancel(topUp)))
                .containsExactly("OPENED", "COMPLETED", "COMPLETED");
    }

    /** S-18.5: an unknown top-up fails at once, not retried, for both FundWallet and Cancel. */
    @Test
    void anUnknownTopUpFailsWithoutRetrying() {
        UUID topUp = UuidV7.generate();

        assertThat(run(Call.fund(topUp), Call.cancel(topUp)))
                .containsExactly("FAILED:FundingNotFound", "FAILED:FundingNotFound");
    }

    @Test
    void aRetryWithAnotherAmountFailsWithoutRetrying() {
        UUID topUp = UuidV7.generate();

        assertThat(
                        run(
                                Call.open(topUp, wallet.customerId(), "100", "INR"),
                                Call.open(topUp, wallet.customerId(), "200", "INR")))
                .containsExactly("OPENED", "FAILED:FundingMismatch");
    }

    @Test
    void aRequestThatCannotDescribeAFundingFailsWithoutRetrying() {
        assertThat(
                        run(
                                Call.open(UuidV7.generate(), wallet.customerId(), "100", "USD"),
                                Call.open(UuidV7.generate(), wallet.customerId(), "ten", "INR"),
                                Call.open(UuidV7.generate(), wallet.customerId(), "0", "INR")))
                .containsOnly("FAILED:InvalidFundingRequest");
    }

    private List<String> run(Call... calls) {
        return temporal.getWorkflowClient()
                .newWorkflowStub(
                        CallerWorkflow.class,
                        WorkflowOptions.newBuilder()
                                .setTaskQueue(CALLER_QUEUE)
                                .setWorkflowId(UUID.randomUUID().toString())
                                // A failure retried by mistake ends here, not in a hung test.
                                .setWorkflowRunTimeout(Duration.ofMinutes(5))
                                .build())
                .run(List.of(calls));
    }

    /** One activity call, in a form Temporal can carry. */
    public record Call(String kind, UUID topUpId, UUID customerId, String amount, String currency) {

        static Call open(UUID topUpId, UUID customerId, String amount, String currency) {
            return new Call("open", topUpId, customerId, amount, currency);
        }

        static Call fund(UUID topUpId) {
            return new Call("fund", topUpId, topUpId, "", "");
        }

        static Call cancel(UUID topUpId) {
            return new Call("cancel", topUpId, topUpId, "", "");
        }
    }

    @WorkflowInterface
    public interface CallerWorkflow {
        @WorkflowMethod
        List<String> run(List<Call> calls);
    }

    /**
     * Makes each call in order and records its answer: the outcome, with the decline code, or the
     * type of the non-retryable failure. The default retry policy is kept, as a real workflow's
     * would be, so a failure only shows up here if the adapter made it non-retryable.
     */
    public static class CallerWorkflowImpl implements CallerWorkflow {

        private final WalletActivities wallet =
                Workflow.newActivityStub(
                        WalletActivities.class,
                        ActivityOptions.newBuilder()
                                .setTaskQueue(WalletActivities.TASK_QUEUE)
                                .setStartToCloseTimeout(Duration.ofSeconds(30))
                                .setRetryOptions(RetryOptions.newBuilder().build())
                                .build());

        @Override
        public List<String> run(List<Call> calls) {
            List<String> answers = new ArrayList<>();
            for (Call call : calls) {
                try {
                    answers.add(answer(call));
                } catch (ActivityFailure e) {
                    answers.add("FAILED:" + ((ApplicationFailure) e.getCause()).getType());
                }
            }
            return answers;
        }

        private String answer(Call call) {
            return switch (call.kind()) {
                case "open" -> {
                    var result =
                            wallet.openFunding(
                                    new OpenFundingRequest(
                                            call.topUpId(),
                                            call.customerId(),
                                            call.amount(),
                                            call.currency()));
                    yield withCode(result.outcome().name(), result.declineCode());
                }
                case "fund" -> {
                    var result = wallet.fundWallet(new FundWalletRequest(call.topUpId()));
                    yield withCode(result.outcome().name(), result.declineCode());
                }
                case "cancel" ->
                        wallet.cancelFunding(new CancelFundingRequest(call.topUpId()))
                                .outcome()
                                .name();
                default -> throw new IllegalArgumentException(call.kind());
            };
        }

        private static String withCode(String outcome, String declineCode) {
            return declineCode == null ? outcome : outcome + ":" + declineCode;
        }
    }
}
