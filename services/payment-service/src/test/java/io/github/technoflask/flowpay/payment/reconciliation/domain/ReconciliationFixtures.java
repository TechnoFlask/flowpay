package io.github.technoflask.flowpay.payment.reconciliation.domain;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.Line;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Top-ups, Disputes and Stripe lines for the reconciliation's tests. ₹500 unless said. */
public final class ReconciliationFixtures {

    public static final Instant AT = Instant.parse("2026-01-10T06:00:00Z");

    private ReconciliationFixtures() {}

    public static Money inr(String amount) {
        return new Money(new BigDecimal(amount), Currency.INR);
    }

    /** 500.00 INR as Stripe reports it. */
    public static ProviderAmount paise(long minor) {
        return new ProviderAmount(minor, "inr");
    }

    public static TopUp topUp(TopUpState state, String paymentIntentId) {
        return topUp(state, paymentIntentId, null, AT);
    }

    /**
     * A Top-up in {@code state} with the facts its state requires: a PaymentIntent from
     * AWAITING_PAYMENT on, a decline reason on the refund states and REFUSED.
     */
    public static TopUp topUp(
            TopUpState state,
            @Nullable String paymentIntentId,
            @Nullable String refundId,
            Instant createdAt) {
        boolean declined =
                switch (state) {
                    case REFUSED,
                            REFUNDING,
                            REFUNDED,
                            REFUND_FAILED,
                            REFUND_NEEDS_ATTENTION,
                            REFUNDED_MANUALLY,
                            DISPUTED ->
                            true;
                    default -> false;
                };
        boolean hasIntent =
                switch (state) {
                    case CREATED, REFUSED, FAILED -> false;
                    default -> true;
                };
        return new TopUp(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "key-" + UUID.randomUUID(),
                inr("500.00"),
                state,
                declined ? "WALLET_BALANCE_CAP_EXCEEDED" : null,
                hasIntent ? paymentIntentId : null,
                refundId,
                createdAt,
                createdAt);
    }

    public static Dispute dispute(String id, DisputeStatus status, String amount) {
        Dispute open =
                Dispute.open(
                        id,
                        "pi_disputed",
                        UUID.randomUUID(),
                        inr(amount),
                        "fraudulent",
                        null,
                        status == DisputeStatus.INQUIRY || status == DisputeStatus.DROPPED
                                ? DisputeStatus.INQUIRY
                                : DisputeStatus.OPEN,
                        AT,
                        AT);
        return open.status() == status ? open : open.moveTo(status, AT);
    }

    public static Line line(
            LineCategory category, String objectId, @Nullable String pi, long minor) {
        return new Line(
                "txn_" + objectId,
                category,
                objectId,
                pi,
                paise(minor),
                new ProviderAmount(0, "inr"));
    }
}
