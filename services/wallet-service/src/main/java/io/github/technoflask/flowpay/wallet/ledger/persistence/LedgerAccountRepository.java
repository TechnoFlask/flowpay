package io.github.technoflask.flowpay.wallet.ledger.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;

import io.github.technoflask.flowpay.wallet.jooq.tables.records.LedgerAccountRecord;
import io.github.technoflask.flowpay.wallet.ledger.domain.Currency;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccount;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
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
                .set(LEDGER_ACCOUNT.BALANCE, account.balance())
                .set(LEDGER_ACCOUNT.CREATED_AT, column(account.createdAt()))
                .execute();
    }

    /** The Wallet's Main Balance; empty only if the Wallet does not exist. */
    public Optional<LedgerAccount> findMainBalance(UUID walletId) {
        return dsl.selectFrom(LEDGER_ACCOUNT)
                .where(LEDGER_ACCOUNT.WALLET_ID.eq(walletId))
                .and(LEDGER_ACCOUNT.KIND.eq(LedgerAccountKind.MAIN_BALANCE.name()))
                .fetchOptional(LedgerAccountRepository::account);
    }

    private static LedgerAccount account(LedgerAccountRecord row) {
        return new LedgerAccount(
                row.getId(),
                LedgerAccountKind.valueOf(row.getKind()),
                row.getWalletId(),
                Currency.valueOf(row.getCurrency()),
                row.getBalance(),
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
