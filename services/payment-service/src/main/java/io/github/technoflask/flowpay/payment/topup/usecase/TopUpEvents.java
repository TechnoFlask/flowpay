package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.contracts.events.payment.TopUpRefunded;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * A Top-up as the event other services read (ADR-0011): the mapping from the domain to the
 * published contract, kept out of {@link AdvanceTopUp}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TopUpEvents {

    static final String AGGREGATE_TYPE = "top-up";

    static OutboxEvent refunded(TopUp topUp) {
        TopUpRefunded payload =
                new TopUpRefunded(
                        topUp.id(),
                        topUp.customerId(),
                        topUp.amount().toPlainString(),
                        topUp.amount().currency().name());
        return new OutboxEvent(
                AGGREGATE_TYPE, topUp.id(), TopUpRefunded.TYPE, TopUpRefunded.VERSION, payload);
    }
}
