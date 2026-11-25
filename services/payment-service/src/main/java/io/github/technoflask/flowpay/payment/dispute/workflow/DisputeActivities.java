package io.github.technoflask.flowpay.payment.dispute.workflow;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeProvider.Reported;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeWorkflow.News;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * payment-service's side of a dispute, as activities: the Dispute record, the disputed Top-up, and
 * the provider's view. Each write is idempotent and answers with the record as stored. A bug (a
 * move the record forbids, a missing row) fails non-retryable; anything else Temporal retries.
 */
@ActivityInterface
public interface DisputeActivities {

    /** Records the dispute unless it is recorded already (one first seen LOST is OPEN). */
    @ActivityMethod(name = "RecordDispute")
    Stored record(News news);

    /** The disputed Top-up now: the hold follows its state (S-22.1). */
    @ActivityMethod(name = "GetDisputedTopUp")
    TopUpView topUp(UUID topUpId);

    /**
     * Records what the hold held; the shortfall is the rest.
     *
     * @param heldAmount a plain decimal string in {@code currency}'s scale
     */
    @ActivityMethod(name = "RecordDisputeHold")
    Stored held(String disputeId, String heldAmount, String currency);

    @ActivityMethod(name = "MoveDispute")
    Stored move(String disputeId, DisputeStatus target);

    /** Where the provider says the dispute stands now (S-22.7). */
    @ActivityMethod(name = "FetchDispute")
    Reported fetch(String disputeId);

    /**
     * The Dispute record, as far as the workflow needs it.
     *
     * @param shortfall null until the hold has run, a plain decimal string once it has
     * @param isNew whether {@link #record} created it just now
     */
    record Stored(DisputeStatus status, @Nullable String shortfall, boolean isNew) {

        /** wallet-service has a hold row to release or forfeit (S-22.6 amended). */
        boolean holdRan() {
            return shortfall != null;
        }
    }

    /**
     * @param amount what the Top-up charged, a plain decimal string
     */
    record TopUpView(TopUpState state, String amount) {}
}
