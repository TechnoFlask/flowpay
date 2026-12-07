package io.github.technoflask.flowpay.contracts.events.payment;

import java.util.Objects;

/**
 * Payload of {@code flowpay.payment.DisputeLost} v1, on topic {@code flowpay.payment.dispute}. A
 * dispute was decided against FlowPay, and its hold has been forfeited. It isn't always final: a
 * late win follows it with {@link DisputeWon}.
 *
 * @param disputeId Stripe's dispute id ({@code dp_…}), opaque
 * @param amount the disputed amount, a plain decimal string in the currency's scale (ADR-0004)
 * @param currency ISO 4217, e.g. {@code INR}
 */
public record DisputeLost(String disputeId, String amount, String currency) {

    public static final String TYPE = "flowpay.payment.DisputeLost";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.payment.dispute";

    public static final int VERSION = 1;

    public DisputeLost {
        Objects.requireNonNull(disputeId, "disputeId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
    }
}
