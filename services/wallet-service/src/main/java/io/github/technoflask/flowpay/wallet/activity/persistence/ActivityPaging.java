package io.github.technoflask.flowpay.wallet.activity.persistence;

import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.SortField;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;

/**
 * The keyset paging every {@code ActivitySource} implementation runs on its own table, so all of
 * them order and filter by the same pair as {@link ActivityPosition}. Takes the table's columns:
 * Activity never names another feature's table.
 */
public final class ActivityPaging {

    private ActivityPaging() {}

    /**
     * Strictly after {@code before} in newest-first order, as one row comparison so a {@code
     * (owner, created_at, id)} index serves it; no condition for the first page.
     */
    public static Condition olderThan(
            Field<OffsetDateTime> occurredAt, Field<UUID> id, @Nullable ActivityPosition before) {
        return before == null
                ? DSL.noCondition()
                : DSL.row(occurredAt, id).lt(Timestamps.toColumn(before.occurredAt()), before.id());
    }

    /** Newest first, ties by the higher ID: {@link ActivityPosition#NEWEST_FIRST} in SQL. */
    public static SortField<?>[] newestFirst(Field<OffsetDateTime> occurredAt, Field<UUID> id) {
        return new SortField<?>[] {occurredAt.desc(), id.desc()};
    }
}
