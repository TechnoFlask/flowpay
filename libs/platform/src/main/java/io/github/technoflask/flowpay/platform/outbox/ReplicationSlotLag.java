package io.github.technoflask.flowpay.platform.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Publishes how far the service's Debezium replication slot is behind the current WAL position, in
 * bytes (ADR-0002: while a connector is down, its slot makes Postgres keep WAL).
 *
 * <p>The gauge is {@code NaN} until Debezium has created the slot and confirmed a position, and
 * whenever the query fails.
 */
public class ReplicationSlotLag {

    static final String METRIC = "flowpay.outbox.replication.slot.lag";

    private static final Logger log = LoggerFactory.getLogger(ReplicationSlotLag.class);

    private final DSLContext dsl;
    private final String slotName;

    public ReplicationSlotLag(DSLContext dsl, String slotName) {
        this.dsl = dsl;
        this.slotName = slotName;
    }

    void register(MeterRegistry registry) {
        Gauge.builder(METRIC, this, ReplicationSlotLag::bytes)
                .description("WAL retained for the outbox's Debezium replication slot")
                .baseUnit("bytes")
                .tag("slot", slotName)
                .register(registry);
    }

    /** The slot's lag in bytes, or {@code NaN} if the slot does not exist or has no position. */
    double bytes() {
        try {
            BigDecimal lag =
                    dsl.fetchOptionalValue(
                                    """
                                    SELECT pg_wal_lsn_diff(pg_current_wal_lsn(), confirmed_flush_lsn)
                                    FROM pg_replication_slots
                                    WHERE slot_name = ?
                                    """,
                                    slotName)
                            .map(value -> (BigDecimal) value)
                            .orElse(null);
            return lag == null ? Double.NaN : lag.doubleValue();
        } catch (RuntimeException e) {
            log.warn("Could not read the lag of replication slot {}", slotName, e);
            return Double.NaN;
        }
    }
}
