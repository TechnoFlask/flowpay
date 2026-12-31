package io.github.technoflask.flowpay.contracts.events.payment;

import java.util.Objects;
import java.util.UUID;

/**
 * Payload of {@code flowpay.payment.TopUpRefunded} v1, on topic {@code flowpay.payment.top-up},
 * keyed by the Top-up id (also {@code ce_subject}). The card was charged, the Wallet wasn't funded,
 * and Stripe says the refund succeeded. notification-service tells the Customer.
 *
 * <p>Not for a Customer paid back by hand: that money didn't go to the card. The card's bank can,
 * rarely, still return a refund weeks later; no event says so.
 *
 * @param amount a plain decimal string in the currency's scale, e.g. {@code "500.00"} (ADR-0004)
 * @param currency ISO 4217, e.g. {@code INR}
 */
public record TopUpRefunded(UUID topUpId, UUID customerId, String amount, String currency) {

    public static final String TYPE = "flowpay.payment.TopUpRefunded";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.payment.top-up";

    public static final int VERSION = 1;

    public TopUpRefunded {
        Objects.requireNonNull(topUpId, "topUpId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
    }
}
