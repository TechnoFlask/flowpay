package io.github.technoflask.flowpay.wallet.ledger.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;

import io.github.technoflask.flowpay.wallet.jooq.tables.records.LedgerAccountRecord;
import io.github.technoflask.flowpay.wallet.ledger.domain.Currency;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccount;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.domain.Money;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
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
 * <p>The insert has no {@code ON CONFLICT}: a second Main Balance for a Wallet ({@code
 * uq_ledger_account_main_balance}) is an Invariant breach, not an outcome. Provisioning only opens
 * one after inserting the Wallet itself, which is what guards against a second.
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
                .set(LEDGER_ACCOUNT.CREATED_AT, column(account.createdAt()))
                .execute();
    }

    /** The Wallet's Main Balance, unlocked; empty only if the Wallet does not exist. */
    public Optional<LedgerAccount> findMainBalance(UUID walletId) {
        return dsl.selectFrom(LEDGER_ACCOUNT)
                .where(LEDGER_ACCOUNT.WALLET_ID.eq(walletId))
                .and(LEDGER_ACCOUNT.KIND.eq(LedgerAccountKind.MAIN_BALANCE.name()))
                .fetchOptional(LedgerAccountRepository::account);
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
     * that chose its own (the idempotent request, I-12.7) keeps it.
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

    private static OffsetDateTime column(Instant instant) {
        if (!instant.truncatedTo(ChronoUnit.MICROS).equals(instant)) {
            throw new IllegalArgumentException(
                    "Timestamps are stored to the microsecond; truncate before saving");
        }
        return instant.atOffset(ZoneOffset.UTC);
    }
}
