package io.github.technoflask.flowpay.payment.topup.persistence;

import static io.github.technoflask.flowpay.payment.jooq.tables.TopUpTrace.TOP_UP_TRACE;

import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * {@code top_up_trace}: the {@code traceparent} each Top-up was created in (S-25.3). Telemetry
 * only; kept apart from {@code top_up} so the business table holds business facts.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class TopUpTraceRepository {

    private final DSLContext dsl;

    /** Written once; a repeat for the same Top-up writes nothing. */
    public void save(UUID topUpId, String traceparent) {
        dsl.insertInto(TOP_UP_TRACE)
                .set(TOP_UP_TRACE.TOP_UP_ID, topUpId)
                .set(TOP_UP_TRACE.TRACEPARENT, traceparent)
                .onConflictDoNothing()
                .execute();
    }

    public Optional<String> find(UUID topUpId) {
        return dsl.select(TOP_UP_TRACE.TRACEPARENT)
                .from(TOP_UP_TRACE)
                .where(TOP_UP_TRACE.TOP_UP_ID.eq(topUpId))
                .fetchOptional(TOP_UP_TRACE.TRACEPARENT);
    }
}
