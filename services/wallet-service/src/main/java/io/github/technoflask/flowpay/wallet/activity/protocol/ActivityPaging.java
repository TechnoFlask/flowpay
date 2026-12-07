package io.github.technoflask.flowpay.wallet.activity.protocol;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.SortField;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;

/**
 * The keyset paging every {@code ActivitySource} implementation runs on its own table, so all of
 * them order and filter by the same pair as {@link ActivityPosition}. Part of the contract for
 * implementing a source, so it sits with it, not in a persistence package: it is the SQL form of
 * {@link ActivityPosition#NEWEST_FIRST}. Takes the table's columns: Activity never names another
 * feature's table.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ActivityPaging {

    /**
     * Strictly after {@code before} in newest-first order, as one row comparison so a {@code
     * (owner, created_at, id)} index serves it; no condition for the first page. A cursor's instant
     * is in whole microseconds ({@code ActivityCursor} refuses anything finer).
     */
    public static Condition olderThan(
            Field<Instant> occurredAt, Field<UUID> id, @Nullable ActivityPosition before) {
        return before == null
                ? DSL.noCondition()
                : DSL.row(occurredAt, id).lt(before.occurredAt(), before.id());
    }

    /** Newest first, ties by the higher ID: {@link ActivityPosition#NEWEST_FIRST} in SQL. */
    public static SortField<?>[] newestFirst(Field<Instant> occurredAt, Field<UUID> id) {
        return new SortField<?>[] {occurredAt.desc(), id.desc()};
    }
}
