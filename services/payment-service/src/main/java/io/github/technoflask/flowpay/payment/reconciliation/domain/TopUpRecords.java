package io.github.technoflask.flowpay.payment.reconciliation.domain;

import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The Top-ups the reconciliation reads, through {@code topup}'s methods, never its table
 * (ADR-0005). Implemented by {@code topup}.
 */
public interface TopUpRecords {

    /** The Top-up whose PaymentIntent this is. */
    Optional<TopUp> byPaymentIntent(String paymentIntentId);

    /**
     * A keyset page of the Top-ups created in {@code [from, to)}, ordered by id.
     *
     * @param after the last id of the previous page; null for the first
     */
    List<TopUp> createdBetween(Instant from, Instant to, @Nullable UUID after, int limit);
}
