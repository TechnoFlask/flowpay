package io.github.technoflask.flowpay.reporting.stock.persistence;

import static io.github.technoflask.flowpay.reporting.jooq.Tables.WALLET;

import io.github.technoflask.flowpay.reporting.jooq.Keys;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * The {@code wallet} table: one row per provisioned Wallet, keyed by its Wallet id. Its {@code
 * pk_wallet} is Expected and never raised (ADR-0007, {@code docs/schema.md}), since {@link #insert}
 * conflicts on it by name and does nothing.
 */
@Repository
@RequiredArgsConstructor
public class WalletRepository {

    private final DSLContext dsl;

    /**
     * @param openedOn the India day it was provisioned
     * @return {@code false} if the Wallet was already counted
     */
    public boolean insert(UUID walletId, LocalDate openedOn) {
        return dsl.insertInto(WALLET)
                        .set(WALLET.WALLET_ID, walletId)
                        .set(WALLET.OPENED_ON, openedOn)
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

    /** How many Wallets were provisioned on that India day or later. */
    public long countSince(LocalDate day) {
        return dsl.fetchCount(WALLET, WALLET.OPENED_ON.ge(day));
    }
}
