package io.github.technoflask.flowpay.payment;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.temporal.activity.ActivityOptions;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The caller's half of the wallet activity contract: a workflow on payment-service's side reaches
 * the activities on {@link WalletActivities#TASK_QUEUE}, with its arguments and results surviving
 * Temporal's JSON round trip. wallet-service is played by a fake on its own worker, as two services
 * would run against one Temporal server. Test-only: no smoke workflow ships.
 */
class WalletActivitiesContractTest {

    private static final String PAYMENT_QUEUE = "payment-test";

    private TestWorkflowEnvironment temporal;
    private RecordingWalletActivities wallet;

    @BeforeEach
    void startTemporal() {
        temporal = TestWorkflowEnvironment.newInstance();
        temporal.newWorker(PAYMENT_QUEUE)
                .registerWorkflowImplementationTypes(
                        SmokeWorkflowImpl.class, CancelSmokeWorkflowImpl.class);
        wallet = new RecordingWalletActivities();
        Worker walletWorker = temporal.newWorker(WalletActivities.TASK_QUEUE);
        walletWorker.registerActivitiesImplementations(wallet);
        temporal.start();
    }

    @AfterEach
    void stopTemporal() {
        temporal.close();
    }

    @Test
    void workflowCallsWalletActivitiesOnWalletsTaskQueue() {
        UUID topUpId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();

        List<String> outcomes =
                smokeWorkflow().run(new OpenFundingRequest(topUpId, customerId, "500.00", "INR"));

        assertThat(wallet.openFundings)
                .containsExactly(new OpenFundingRequest(topUpId, customerId, "500.00", "INR"));
        assertThat(wallet.fundWallets).containsExactly(new FundWalletRequest(topUpId));
        assertThat(outcomes).containsExactly("OPENED", "COMPLETED");
    }

    @Test
    void declineCodeTravelsBackToTheWorkflow() {
        wallet.openFundingResult = OpenFundingResult.declined("WALLET_BALANCE_CAP_EXCEEDED");

        List<String> outcomes =
                smokeWorkflow()
                        .run(
                                new OpenFundingRequest(
                                        UUID.randomUUID(), UUID.randomUUID(), "500.00", "INR"));

        assertThat(outcomes).containsExactly("DECLINED:WALLET_BALANCE_CAP_EXCEEDED");
        assertThat(wallet.fundWallets).isEmpty();
    }

    @Test
    void cancelReachesTheWalletAndItsStatusTravelsBack() {
        UUID topUpId = UUID.randomUUID();
        wallet.cancelFundingResult = new CancelFundingResult(CancelFundingResult.Outcome.COMPLETED);

        String outcome = stub(CancelSmokeWorkflow.class).run(new CancelFundingRequest(topUpId));

        assertThat(wallet.cancelFundings).containsExactly(new CancelFundingRequest(topUpId));
        assertThat(outcome).isEqualTo("COMPLETED");
    }

    private SmokeWorkflow smokeWorkflow() {
        return stub(SmokeWorkflow.class);
    }

    private <W> W stub(Class<W> workflow) {
        WorkflowClient client = temporal.getWorkflowClient();
        return client.newWorkflowStub(
                workflow,
                WorkflowOptions.newBuilder()
                        .setTaskQueue(PAYMENT_QUEUE)
                        .setWorkflowId(UUID.randomUUID().toString())
                        .build());
    }

    @WorkflowInterface
    public interface SmokeWorkflow {
        @WorkflowMethod
        List<String> run(OpenFundingRequest request);
    }

    @WorkflowInterface
    public interface CancelSmokeWorkflow {
        @WorkflowMethod
        String run(CancelFundingRequest request);
    }

    /** Opens the Funding, then funds the Wallet unless the opening was declined. */
    public static class SmokeWorkflowImpl implements SmokeWorkflow {

        private final WalletActivities wallet = walletStub();

        @Override
        public List<String> run(OpenFundingRequest request) {
            OpenFundingResult opened = wallet.openFunding(request);
            if (opened.outcome() == OpenFundingResult.Outcome.DECLINED) {
                return List.of("DECLINED:" + opened.declineCode());
            }
            FundWalletResult funded = wallet.fundWallet(new FundWalletRequest(request.topUpId()));
            return List.of(opened.outcome().name(), funded.outcome().name());
        }
    }

    /** Cancels the Funding and returns its status. */
    public static class CancelSmokeWorkflowImpl implements CancelSmokeWorkflow {

        private final WalletActivities wallet = walletStub();

        @Override
        public String run(CancelFundingRequest request) {
            return wallet.cancelFunding(request).outcome().name();
        }
    }

    private static WalletActivities walletStub() {
        return Workflow.newActivityStub(
                WalletActivities.class,
                ActivityOptions.newBuilder()
                        .setTaskQueue(WalletActivities.TASK_QUEUE)
                        .setStartToCloseTimeout(Duration.ofSeconds(10))
                        .build());
    }

    /** Stands in for wallet-service's implementation; records what reached it. */
    static class RecordingWalletActivities implements WalletActivities {

        final List<OpenFundingRequest> openFundings = new CopyOnWriteArrayList<>();
        final List<FundWalletRequest> fundWallets = new CopyOnWriteArrayList<>();
        final List<CancelFundingRequest> cancelFundings = new CopyOnWriteArrayList<>();
        volatile OpenFundingResult openFundingResult = OpenFundingResult.opened();
        volatile CancelFundingResult cancelFundingResult =
                new CancelFundingResult(CancelFundingResult.Outcome.CANCELLED);

        @Override
        public OpenFundingResult openFunding(OpenFundingRequest request) {
            openFundings.add(request);
            return openFundingResult;
        }

        @Override
        public FundWalletResult fundWallet(FundWalletRequest request) {
            fundWallets.add(request);
            return FundWalletResult.completed();
        }

        @Override
        public CancelFundingResult cancelFunding(CancelFundingRequest request) {
            cancelFundings.add(request);
            return cancelFundingResult;
        }
    }
}
