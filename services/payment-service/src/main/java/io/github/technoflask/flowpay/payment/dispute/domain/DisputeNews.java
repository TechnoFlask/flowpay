package io.github.technoflask.flowpay.payment.dispute.domain;

import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A dispute as the provider last reported it, checked against its Top-up: what the Dispute workflow
 * is started or woken with.
 *
 * @param reason the provider's reason, as sent
 * @param evidenceDueBy the provider's deadline for evidence, if it gives one
 * @param openedAt when the provider opened the dispute
 */
public record DisputeNews(
        String disputeId,
        String paymentIntentId,
        UUID topUpId,
        Money amount,
        String reason,
        @Nullable Instant evidenceDueBy,
        DisputeStatus status,
        Instant openedAt) {}
