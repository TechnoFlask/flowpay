package io.github.technoflask.flowpay.payment.dispute.usecase;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeSaga;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeSaga.HeldStepDecision;
import io.github.technoflask.flowpay.payment.dispute.persistence.DisputeRepository;
import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.DisputeResource;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * An operator decides a money step a dispute's workflow holds for them: wallet-service refused the
 * hold, release or forfeit for good, because the two services disagree about the money. Once the
 * data is fixed they retry it; if they settled it by hand they skip it.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class DecideDisputeMoneyStep {

    private final DisputeRepository disputes;
    private final DisputeSaga saga;
    private final Authorizer authorizer;

    /** What the operator is told. */
    public enum Result {
        /** The workflow took the decision. */
        TAKEN,
        /** No such dispute. */
        NOT_FOUND,
        /** Its workflow holds no money step, so there is nothing to decide. */
        NOT_WAITING
    }

    /**
     * @throws io.github.technoflask.flowpay.platform.authz.PolicyDeniedException if the caller
     *     isn't {@code ops}
     * @throws DisputeSaga.UnavailableException if the workflow can't be reached
     */
    public Result decide(String disputeId, HeldStepDecision decision) {
        authorizer.enforce(Action.DECIDE_DISPUTE_MONEY_STEP, new DisputeResource(disputeId));
        if (disputes.find(disputeId).isEmpty()) {
            return Result.NOT_FOUND;
        }
        return saga.decideHeldStep(disputeId, decision) ? Result.TAKEN : Result.NOT_WAITING;
    }
}
