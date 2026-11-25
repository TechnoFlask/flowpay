package io.github.technoflask.flowpay.payment.dispute.api;

import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.HoldForDisputeRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivityFailures;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.ActivityImpl;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** wallet-service's side of a dispute, for the Spring tests: holds the whole amount asked. */
@TestConfiguration
class DisputeFakes {

    @Bean
    FakeHolds fakeHolds() {
        return new FakeHolds();
    }

    /** wallet-service's worker for dispute holds; refuses the holds it is told to. */
    @ActivityImpl(taskQueues = WalletActivities.TASK_QUEUE)
    static class FakeHolds implements DisputeHoldActivities {

        /** Each call, as {@code "<activity> <dispute id>"}. */
        final List<String> calls = new CopyOnWriteArrayList<>();

        /** Disputes whose hold wallet-service refuses for good. */
        final Set<String> refused = ConcurrentHashMap.newKeySet();

        private final Map<String, String> held = new ConcurrentHashMap<>();

        /** This dispute's calls: the fake is shared by every test in the context. */
        List<String> callsFor(String disputeId) {
            return calls.stream().filter(call -> call.endsWith(" " + disputeId)).toList();
        }

        @Override
        public DisputeHoldResult holdForDispute(HoldForDisputeRequest request) {
            calls.add("hold " + request.disputeId());
            if (refused.contains(request.disputeId())) {
                throw ApplicationFailure.newNonRetryableFailure(
                        "Funding isn't Completed", WalletActivityFailures.DISPUTE_HOLD_MISMATCH);
            }
            held.putIfAbsent(request.disputeId(), request.amount());
            return new DisputeHoldResult(held.get(request.disputeId()), request.currency());
        }

        @Override
        public DisputeHoldResult releaseDisputeHold(DisputeHoldRequest request) {
            calls.add("release " + request.disputeId());
            return new DisputeHoldResult(held.getOrDefault(request.disputeId(), "0.00"), "INR");
        }

        @Override
        public DisputeHoldResult forfeitDisputeHold(DisputeHoldRequest request) {
            calls.add("forfeit " + request.disputeId());
            return new DisputeHoldResult(held.getOrDefault(request.disputeId(), "0.00"), "INR");
        }
    }
}
