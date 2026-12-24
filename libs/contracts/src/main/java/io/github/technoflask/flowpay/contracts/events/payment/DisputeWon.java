package io.github.technoflask.flowpay.contracts.events.payment;

import java.util.Objects;

/**
 * Payload of {@code flowpay.payment.DisputeWon} v1, on topic {@code flowpay.payment.dispute}. A
 * dispute was decided in FlowPay's favour, and any money it held is back. It can follow {@link
 * DisputeLost} for the same dispute (a late win), and it can be a dispute's first event (first seen
 * already won). Either way it is still one dispute: count disputes, not events.
 *
 * @param disputeId Stripe's dispute id ({@code dp_…}), opaque
 * @param amount the disputed amount, a plain decimal string in the currency's scale (ADR-0004)
 * @param currency ISO 4217, e.g. {@code INR}
 */
public record DisputeWon(String disputeId, String amount, String currency) {

    public static final String TYPE = "flowpay.payment.DisputeWon";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.payment.dispute";

    public static final int VERSION = 1;

    public DisputeWon {
        Objects.requireNonNull(disputeId, "disputeId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
    }
}
