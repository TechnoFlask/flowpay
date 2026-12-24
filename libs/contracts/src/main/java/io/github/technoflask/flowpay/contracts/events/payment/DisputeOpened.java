package io.github.technoflask.flowpay.contracts.events.payment;

import java.util.Objects;

/**
 * Payload of {@code flowpay.payment.DisputeOpened} v1, on topic {@code flowpay.payment.dispute}. A
 * dispute became OPEN: recorded OPEN when first seen, or escalated from an inquiry. A dispute first
 * seen already won has no Opened, only {@link DisputeWon}; consumers must not require one before
 * the other.
 *
 * @param disputeId Stripe's dispute id ({@code dp_…}), opaque
 * @param amount the disputed amount, a plain decimal string in the currency's scale, e.g. {@code
 *     "300.00"} (ADR-0004)
 * @param currency ISO 4217, e.g. {@code INR}
 */
public record DisputeOpened(String disputeId, String amount, String currency) {

    public static final String TYPE = "flowpay.payment.DisputeOpened";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.payment.dispute";

    public static final int VERSION = 1;

    public DisputeOpened {
        Objects.requireNonNull(disputeId, "disputeId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
    }
}
