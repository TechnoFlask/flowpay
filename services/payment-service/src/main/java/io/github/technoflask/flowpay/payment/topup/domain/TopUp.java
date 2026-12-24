package io.github.technoflask.flowpay.payment.topup.domain;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.jspecify.annotations.Nullable;

/**
 * A Customer's card payment that funds their Wallet (CONTEXT.md). Its id is also the workflow id
 * and the Funding's id (S-18.8).
 *
 * @param idempotencyKey the client's key for the request that created it (S-19.2)
 * @param walletDeclineReason wallet-service's decline code whenever the Wallet said no: REFUSED
 *     before the charge, or a refund state after it, where it may also be our own {@code
 *     PAYMENT_FUNDING_FAILED} (funding the Wallet broke); else null
 * @param paymentIntentId Stripe's {@code pi_…} from AWAITING_PAYMENT on; else null
 * @param refundId Stripe's {@code re_…} once the refund has an outcome; else null
 */
public record TopUp(
        UUID id,
        UUID customerId,
        String idempotencyKey,
        Money amount,
        TopUpState state,
        @Nullable String walletDeclineReason,
        @Nullable String paymentIntentId,
        @Nullable String refundId,
        Instant createdAt,
        Instant updatedAt) {

    public TopUp {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /**
     * The smallest top-up in a currency (S-16.16): clears Stripe's per-charge minimum, keeps fees
     * from eating a tiny top-up, and blunts card testing with small charges. Payment's own rule,
     * not a copy of the Wallet's: an exhaustive switch, so a new {@link Currency} doesn't compile
     * until it has a minimum.
     */
    public static Money minimumFor(Currency currency) {
        return switch (currency) {
            case INR -> new Money(new BigDecimal("100"), currency);
        };
    }

    /**
     * A new Top-up, CREATED. The currency is the client's; Open Funding checks it against the
     * Wallet's, which is the only record of it (row 0.29).
     *
     * @throws BelowMinimumException if the amount is under its currency's minimum
     */
    public static TopUp create(
            UUID id, UUID customerId, String idempotencyKey, Money amount, Instant now) {
        Money minimum = minimumFor(amount.currency());
        if (amount.compareTo(minimum) < 0) {
            throw new BelowMinimumException(minimum);
        }
        return new TopUp(
                id,
                customerId,
                idempotencyKey,
                amount,
                TopUpState.CREATED,
                null,
                null,
                null,
                now,
                now);
    }

    /**
     * Whether a repeated request with the same key asks for the same thing: the same amount in the
     * same currency.
     */
    public boolean isSameRequestAs(Money requested) {
        return amount.equals(requested);
    }

    /** A top-up under its currency's {@link #minimumFor minimum}. */
    @Getter
    @Accessors(fluent = true)
    public static final class BelowMinimumException extends RuntimeException {

        private final Money minimum;

        public BelowMinimumException(Money minimum) {
            super("A top-up is at least " + minimum);
            this.minimum = minimum;
        }
    }
}
