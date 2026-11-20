package io.github.technoflask.flowpay.payment.topup.persistence;

import static io.github.technoflask.flowpay.payment.jooq.tables.PaymentEvent.PAYMENT_EVENT;

import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * Writes {@code payment_event}: one row per provider event we handled (S-16.11, S-20.8). An audit
 * trail, never read to decide anything.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class PaymentEventLog {

    private final DSLContext dsl;

    /** A repeat of the same event id writes nothing ({@code ON CONFLICT DO NOTHING}). */
    public void record(
            String eventId,
            String type,
            @Nullable String paymentIntentId,
            @Nullable UUID topUpId,
            String outcome,
            Instant receivedAt) {
        dsl.insertInto(PAYMENT_EVENT)
                .set(PAYMENT_EVENT.ID, eventId)
                .set(PAYMENT_EVENT.TYPE, type)
                .set(PAYMENT_EVENT.PAYMENT_INTENT_ID, paymentIntentId)
                .set(PAYMENT_EVENT.TOP_UP_ID, topUpId)
                .set(PAYMENT_EVENT.OUTCOME, outcome)
                .set(PAYMENT_EVENT.RECEIVED_AT, Timestamps.toColumn(receivedAt))
                .onConflictDoNothing()
                .execute();
    }
}
