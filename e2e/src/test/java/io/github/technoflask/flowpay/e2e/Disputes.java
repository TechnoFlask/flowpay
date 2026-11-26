package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.e2e.TopUps.TopUp;
import java.util.UUID;

/**
 * A Stripe dispute on a top-up's payment, as Stripe's webhooks tell payment-service (StripeFake).
 * Each webhook is the whole disputed amount; the status is Stripe's word for it.
 */
final class Disputes {

    private Disputes() {}

    /** One dispute: Stripe's {@code dp_…} id and the top-up it is on. */
    record Dispute(String id, TopUp topUp) {

        /** {@code charge.dispute.created}, needing a response: OPEN. */
        String opened() {
            return event("charge.dispute.created", "needs_response");
        }

        /** {@code charge.dispute.closed} with {@code won} or {@code lost}. */
        String closed(String stripeStatus) {
            return event("charge.dispute.closed", stripeStatus);
        }

        private String event(String type, String stripeStatus) {
            return StripeFake.disputeEvent(
                    type, id, topUp.paymentIntentId(), topUp.minorUnits(), stripeStatus);
        }
    }

    /** A new dispute on the top-up's payment; nothing is sent yet. */
    static Dispute on(TopUp topUp) {
        return new Dispute("dp_e2e" + UUID.randomUUID().toString().replace("-", ""), topUp);
    }

    /** Sends the webhook; payment-service answers 200 to everything it verified. */
    static void deliver(String event) {
        assertThat(StripeFake.deliverDispute(event)).isEqualTo(200);
    }
}
