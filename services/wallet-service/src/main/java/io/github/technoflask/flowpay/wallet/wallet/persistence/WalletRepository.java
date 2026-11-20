package io.github.technoflask.flowpay.wallet.wallet.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Handle.HANDLE;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Wallet.WALLET;

import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes {@code wallet} and {@code handle}. Saves are explicit (ADR-0008).
 *
 * <p>Both provisioning conflicts are normal outcomes, not violations: each insert names its {@code
 * ON CONFLICT} column, so the transaction stays usable and any other violation still throws (a bare
 * {@code ON CONFLICT DO NOTHING} would swallow {@code uq_handle_current_wallet}, an Invariant
 * breach).
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class WalletRepository {

    private final DSLContext dsl;

    /**
     * Inserts the Wallet row unless the Customer already has one. A racing insert for the same
     * Customer waits on {@code uq_wallet_customer} for the first to commit or roll back.
     *
     * @return false if the Customer already has a Wallet; nothing was inserted
     */
    public boolean insertIfNoneForCustomer(Wallet wallet) {
        return dsl.insertInto(WALLET)
                        .set(WALLET.ID, wallet.id())
                        .set(WALLET.CUSTOMER_ID, wallet.customerId())
                        .set(WALLET.STATUS, wallet.status().name())
                        .set(WALLET.LIMIT_TIER, wallet.limitTier().value())
                        .set(WALLET.PROVISIONED_AT, Timestamps.toColumn(wallet.provisionedAt()))
                        .onConflict(WALLET.CUSTOMER_ID)
                        .doNothing()
                        .execute()
                == 1;
    }

    /**
     * Assigns the Wallet's Handle as its current one, unless the Handle was ever assigned before
     * (current or retired: {@code pk_handle}).
     *
     * @return false if the Handle is taken; nothing was inserted
     */
    public boolean claimHandle(Wallet wallet) {
        return dsl.insertInto(HANDLE)
                        .set(HANDLE.HANDLE_, wallet.handle().value())
                        .set(HANDLE.WALLET_ID, wallet.id())
                        .onConflict(HANDLE.HANDLE_)
                        .doNothing()
                        .execute()
                == 1;
    }

    /** The Wallet with its current Handle. */
    public Optional<Wallet> find(UUID walletId) {
        return findCurrent(WALLET.ID.eq(walletId));
    }

    /** The Customer's Wallet with its current Handle. */
    public Optional<Wallet> findByCustomer(UUID customerId) {
        return findCurrent(WALLET.CUSTOMER_ID.eq(customerId));
    }

    /**
     * The Wallet whose current Handle this is. A retired Handle finds nothing: a Customer who
     * changed their Handle to get away from someone must not stay reachable by the old one, and
     * since a Handle is never reassigned, refusing it cannot send money to the wrong Wallet.
     */
    public Optional<Wallet> findByCurrentHandle(Handle handle) {
        return findCurrent(HANDLE.HANDLE_.eq(handle.value()));
    }

    private Optional<Wallet> findCurrent(Condition condition) {
        return dsl.select(
                        WALLET.ID,
                        WALLET.CUSTOMER_ID,
                        WALLET.STATUS,
                        WALLET.LIMIT_TIER,
                        WALLET.PROVISIONED_AT,
                        HANDLE.HANDLE_)
                .from(WALLET)
                .join(HANDLE)
                .on(HANDLE.WALLET_ID.eq(WALLET.ID))
                .and(HANDLE.RETIRED_AT.isNull())
                .where(condition)
                .fetchOptional(
                        row ->
                                new Wallet(
                                        row.get(WALLET.ID),
                                        row.get(WALLET.CUSTOMER_ID),
                                        new Handle(row.get(HANDLE.HANDLE_)),
                                        WalletStatus.valueOf(row.get(WALLET.STATUS)),
                                        new LimitTierName(row.get(WALLET.LIMIT_TIER)),
                                        row.get(WALLET.PROVISIONED_AT).toInstant()));
    }

    /**
     * The Wallet's status as last committed. A money movement reads it after locking the Wallet's
     * Ledger Accounts, so it is at least as fresh as the locks.
     *
     * @throws IllegalStateException if the Wallet does not exist: the caller found it earlier in
     *     the same transaction, and Wallets are never deleted
     */
    public WalletStatus statusOf(UUID walletId) {
        return dsl.select(WALLET.STATUS)
                .from(WALLET)
                .where(WALLET.ID.eq(walletId))
                .fetchOptional(row -> WalletStatus.valueOf(row.value1()))
                .orElseThrow(() -> new IllegalStateException("No Wallet " + walletId));
    }
}
