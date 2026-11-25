package io.github.technoflask.flowpay.wallet.dispute.api;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.HoldForDisputeRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import io.temporal.activity.ActivityOptions;
import io.temporal.client.WorkflowOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.testing.TestWorkflowEnvironment;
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
 * The implementer's half of the dispute hold activity contract: a workflow calls the real adapter,
 * backed by the real use cases and Postgres, through Temporal, so every argument, answer and
 * failure type survives Temporal's serialization. The workflow keeps Temporal's default retry
 * policy, so a failure reaches it only if the adapter made it non-retryable.
 */
@SpringBootTest
class DisputeHoldActivitiesAdapterTest {

    private static final String CALLER_QUEUE = "dispute-adapter-test";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private DisputeHoldActivitiesAdapter adapter;
    @Autowired private TestFundings testFundings;
    @Autowired private Ledger ledger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;

    private TestWorkflowEnvironment temporal;
    private Wallet wallet;
    private Funding topUp;

    @BeforeEach
    void setUp() {
        temporal = TestWorkflowEnvironment.newInstance();
        temporal.newWorker(CALLER_QUEUE)
                .registerWorkflowImplementationTypes(CallerWorkflowImpl.class);
        temporal.newWorker(WalletActivities.TASK_QUEUE).registerActivitiesImplementations(adapter);
        temporal.start();
        wallet = TestWallets.provision(provision, tx);
        topUp = testFundings.topUp(wallet, "500");
    }

    @AfterEach
    void tearDown() {
        temporal.close();
    }

    /** Every call twice, as Temporal retries do: the same answers, and the money moves once. */
    @Test
    void retriedCallsGetTheSameAnswersAndMoveTheMoneyOnce() {
        String dispute = disputeId();
        Call hold = Call.hold(dispute, topUp.id(), "300.00", "INR");

        assertThat(run(hold, hold, Call.release(dispute), Call.release(dispute)))
                .containsExactly(
                        "HELD:300.00 INR", "HELD:300.00 INR", "HELD:300.00 INR", "HELD:300.00 INR");
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("500"));
    }

    @Test
    void contradictionsFailWithoutRetrying() {
        String released = disputeId();
        Funding pending = testFundings.open(wallet, "100");

        assertThat(
                        run(
                                Call.hold(disputeId(), UuidV7.generate(), "1", "INR"),
                                Call.hold(disputeId(), pending.id(), "100", "INR"),
                                Call.hold(released, topUp.id(), "300", "INR"),
                                Call.hold(released, topUp.id(), "299", "INR"),
                                Call.release(released),
                                Call.forfeit(released),
                                Call.forfeit(disputeId())))
                .containsExactly(
                        "FAILED:FundingNotFound",
                        "FAILED:DisputeHoldMismatch",
                        "HELD:300.00 INR",
                        "FAILED:DisputeHoldMismatch",
                        "HELD:300.00 INR",
                        "FAILED:DisputeHoldConflict",
                        "FAILED:DisputeHoldNotFound");
    }

    @Test
    void aRequestThatCannotDescribeAHoldFailsWithoutRetrying() {
        assertThat(
                        run(
                                Call.hold(disputeId(), topUp.id(), "100", "USD"),
                                Call.hold(disputeId(), topUp.id(), "ten", "INR"),
                                Call.hold(disputeId(), topUp.id(), "0", "INR"),
                                Call.hold("", topUp.id(), "100", "INR")))
                .containsOnly("FAILED:InvalidDisputeHoldRequest");
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("500"));
    }

    private static String disputeId() {
        return "du_" + UuidV7.generate();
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
    public record Call(
            String kind, String disputeId, UUID topUpId, String amount, String currency) {

        static Call hold(String disputeId, UUID topUpId, String amount, String currency) {
            return new Call("hold", disputeId, topUpId, amount, currency);
        }

        static Call release(String disputeId) {
            return new Call("release", disputeId, UuidV7.generate(), "", "");
        }

        static Call forfeit(String disputeId) {
            return new Call("forfeit", disputeId, UuidV7.generate(), "", "");
        }
    }

    @WorkflowInterface
    public interface CallerWorkflow {
        @WorkflowMethod
        List<String> run(List<Call> calls);
    }

    /**
     * Makes each call in order and records its answer: {@code HELD:<amount> <currency>}, or the
     * type of the non-retryable failure.
     */
    public static class CallerWorkflowImpl implements CallerWorkflow {

        private final DisputeHoldActivities wallet =
                Workflow.newActivityStub(
                        DisputeHoldActivities.class,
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
                    DisputeHoldResult result = answer(call);
                    answers.add("HELD:" + result.heldAmount() + " " + result.currency());
                } catch (ActivityFailure e) {
                    answers.add("FAILED:" + ((ApplicationFailure) e.getCause()).getType());
                }
            }
            return answers;
        }

        private DisputeHoldResult answer(Call call) {
            return switch (call.kind()) {
                case "hold" ->
                        wallet.holdForDispute(
                                new HoldForDisputeRequest(
                                        call.disputeId(),
                                        call.topUpId(),
                                        call.amount(),
                                        call.currency()));
                case "release" ->
                        wallet.releaseDisputeHold(new DisputeHoldRequest(call.disputeId()));
                case "forfeit" ->
                        wallet.forfeitDisputeHold(new DisputeHoldRequest(call.disputeId()));
                default -> throw new IllegalArgumentException(call.kind());
            };
        }
    }
}
