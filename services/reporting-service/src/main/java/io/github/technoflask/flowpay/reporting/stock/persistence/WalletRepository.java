package io.github.technoflask.flowpay.reporting.stock.persistence;

import static io.github.technoflask.flowpay.reporting.jooq.Tables.WALLET;

import io.github.technoflask.flowpay.reporting.jooq.Keys;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * The {@code wallet} table: one row per provisioned Wallet, keyed by its event id. Its {@code
 * pk_wallet} is Expected and never raised (ADR-0007, {@code docs/schema.md}), since {@link #insert}
 * conflicts on it by name and does nothing.
 */
@Repository
@RequiredArgsConstructor
public class WalletRepository {

    private final DSLContext dsl;

    /**
     * @return {@code false} if the event was already recorded
     */
    public boolean insert(UUID eventId) {
        return dsl.insertInto(WALLET)
                        .set(WALLET.EVENT_ID, eventId)
                        .onConflictOnConstraint(Keys.PK_WALLET)
                        .doNothing()
                        .execute()
                == 1;
    }

    /**
     * How many Wallets were provisioned. Postgres counts by reading every row, which at one narrow
     * row per Wallet stays cheap at FlowPay's size.
     */
    public long count() {
        return dsl.fetchCount(WALLET);
    }
}
