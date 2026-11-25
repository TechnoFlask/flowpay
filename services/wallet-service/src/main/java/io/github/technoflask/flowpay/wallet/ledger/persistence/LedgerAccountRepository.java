package io.github.technoflask.flowpay.wallet.ledger.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.LedgerAccountRecord;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccount;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes {@code ledger_account}. Saves are explicit (ADR-0008).
 *
 * <p>The insert has no {@code ON CONFLICT}: a second Main Balance or Disputed account for a Wallet
 * ({@code uq_ledger_account_main_balance}, {@code uq_ledger_account_disputed}) is an Invariant
 * breach, not an outcome. Provisioning only opens them after inserting the Wallet itself, which is
 * what guards against a second.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LedgerAccountRepository {

    private final DSLContext dsl;

    public void insert(LedgerAccount account) {
        dsl.insertInto(LEDGER_ACCOUNT)
                .set(LEDGER_ACCOUNT.ID, account.id())
                .set(LEDGER_ACCOUNT.KIND, account.kind().name())
                .set(LEDGER_ACCOUNT.WALLET_ID, account.walletId())
                .set(LEDGER_ACCOUNT.CURRENCY, account.currency().name())
                .set(LEDGER_ACCOUNT.BALANCE, account.balance().amount())
                .set(LEDGER_ACCOUNT.CREATED_AT, Timestamps.toColumn(account.createdAt()))
                .execute();
    }

    /** The Wallet's Main Balance, unlocked; empty only if the Wallet does not exist. */
    public Optional<LedgerAccount> findMainBalance(UUID walletId) {
        return findCustomerAccount(walletId, LedgerAccountKind.MAIN_BALANCE);
    }

    /** The Wallet's Disputed account, unlocked; empty only if the Wallet does not exist. */
    public Optional<LedgerAccount> findDisputed(UUID walletId) {
        return findCustomerAccount(walletId, LedgerAccountKind.DISPUTED);
    }

    private Optional<LedgerAccount> findCustomerAccount(UUID walletId, LedgerAccountKind kind) {
        return dsl.selectFrom(LEDGER_ACCOUNT)
                .where(LEDGER_ACCOUNT.WALLET_ID.eq(walletId))
                .and(LEDGER_ACCOUNT.KIND.eq(kind.name()))
                .fetchOptional(LedgerAccountRepository::account);
    }

    /**
     * The ids of every Customer Ledger Account of the Wallet (its Main Balance and Disputed
     * account), unlocked: to pass all of them to one lock.
     */
    public List<UUID> findCustomerAccountIds(UUID walletId) {
        return dsl.select(LEDGER_ACCOUNT.ID)
                .from(LEDGER_ACCOUNT)
                .where(LEDGER_ACCOUNT.WALLET_ID.eq(walletId))
                .fetch(LEDGER_ACCOUNT.ID);
    }

    /**
     * What the Wallet holds: the sum of its Customer Ledger Accounts as last committed, unlocked.
     * Zero if it has none.
     */
    public Money sumCustomerBalances(UUID walletId, Currency currency) {
        BigDecimal sum =
                dsl.select(DSL.coalesce(DSL.sum(LEDGER_ACCOUNT.BALANCE), BigDecimal.ZERO))
                        .from(LEDGER_ACCOUNT)
                        .where(LEDGER_ACCOUNT.WALLET_ID.eq(walletId))
                        .fetchSingle()
                        .value1();
        return new Money(sum, currency);
    }

    /** The System Ledger Account of a kind in a currency ({@code uq_ledger_account_system}). */
    public Optional<UUID> findSystemAccountId(LedgerAccountKind kind, Currency currency) {
        if (kind.isCustomer()) {
            throw new IllegalArgumentException(kind + " is not a System kind");
        }
        return dsl.select(LEDGER_ACCOUNT.ID)
                .from(LEDGER_ACCOUNT)
                .where(LEDGER_ACCOUNT.KIND.eq(kind.name()))
                .and(LEDGER_ACCOUNT.CURRENCY.eq(currency.name()))
                .and(LEDGER_ACCOUNT.WALLET_ID.isNull())
                .fetchOptional(LEDGER_ACCOUNT.ID);
    }

    /**
     * Locks the accounts with {@code SELECT … FOR UPDATE} and reads them under the locks. Postgres
     * locks rows as they leave the sort, so every caller takes them in ascending {@code id} order
     * (ADR-0006): two transactions wanting the same accounts queue instead of deadlocking. The
     * order is the database's uuid order; it is never re-sorted in Java, whose {@code
     * UUID.compareTo} orders differently.
     *
     * @return the accounts found, in lock order; fewer than asked if some do not exist
     */
    public List<LedgerAccount> lockInIdOrder(Collection<UUID> ids) {
        return dsl.selectFrom(LEDGER_ACCOUNT)
                .where(LEDGER_ACCOUNT.ID.in(ids))
                .orderBy(LEDGER_ACCOUNT.ID)
                .forUpdate()
                .fetch(LedgerAccountRepository::account);
    }

    /**
     * Sets {@code lock_timeout} for the rest of the transaction, unless it is already set: a caller
     * that chose its own (the idempotent request) keeps it.
     */
    public void limitLockWaitUnlessSet(Duration timeout) {
        dsl.execute(
                "SELECT set_config('lock_timeout', {0}, true)"
                        + " WHERE current_setting('lock_timeout') = '0'",
                DSL.inline(timeout.toMillis() + "ms"));
    }

    /**
     * Adds the amount to the stored balance, relative to what is in the row.
     *
     * @return the balance after the update; empty if the account does not exist
     */
    public Optional<Money> addToBalance(UUID id, Money amount) {
        return dsl.update(LEDGER_ACCOUNT)
                .set(LEDGER_ACCOUNT.BALANCE, LEDGER_ACCOUNT.BALANCE.plus(amount.amount()))
                .where(LEDGER_ACCOUNT.ID.eq(id))
                .and(LEDGER_ACCOUNT.CURRENCY.eq(amount.currency().name()))
                .returning(LEDGER_ACCOUNT.BALANCE)
                .fetchOptional(row -> new Money(row.getBalance(), amount.currency()));
    }

    private static LedgerAccount account(LedgerAccountRecord row) {
        return new LedgerAccount(
                row.getId(),
                LedgerAccountKind.valueOf(row.getKind()),
                row.getWalletId(),
                new Money(row.getBalance(), Currency.valueOf(row.getCurrency())),
                row.getCreatedAt().toInstant());
    }
}
