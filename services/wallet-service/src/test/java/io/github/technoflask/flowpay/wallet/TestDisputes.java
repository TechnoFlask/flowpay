package io.github.technoflask.flowpay.wallet;

import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Outbox.OUTBOX;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Dispute holds, for tests: the Disputed account's balance, money moved into it straight through
 * the Ledger (for tests of what a Wallet holds, not of the hold), and the hold events a Wallet
 * announced.
 */
@Component
@RequiredArgsConstructor
public class TestDisputes {

    private final Ledger ledger;
    private final DSLContext dsl;
    private final TransactionTemplate tx;
    private final ObjectMapper json;

    /** The payloads of the Wallet's outbox events of this type, oldest first. */
    public List<JsonNode> events(UUID walletId, String type) {
        return dsl.select(OUTBOX.PAYLOAD)
                .from(OUTBOX)
                .where(OUTBOX.AGGREGATE_ID.eq(walletId))
                .and(OUTBOX.TYPE.eq(type))
                .orderBy(OUTBOX.OCCURRED_AT, OUTBOX.ID)
                .fetch(row -> json.readTree(row.value1().data()));
    }

    /** The Wallet's Disputed account, read straight from {@code ledger_account}. */
    public UUID disputedAccountId(UUID walletId) {
        return dsl.select(LEDGER_ACCOUNT.ID)
                .from(LEDGER_ACCOUNT)
                .where(LEDGER_ACCOUNT.WALLET_ID.eq(walletId))
                .and(LEDGER_ACCOUNT.KIND.eq(LedgerAccountKind.DISPUTED.name()))
                .fetchSingle(LEDGER_ACCOUNT.ID);
    }

    /** The Wallet's Disputed account balance, as committed. */
    public Money disputedBalance(UUID walletId) {
        return dsl.select(LEDGER_ACCOUNT.BALANCE, LEDGER_ACCOUNT.CURRENCY)
                .from(LEDGER_ACCOUNT)
                .where(LEDGER_ACCOUNT.ID.eq(disputedAccountId(walletId)))
                .fetchSingle(row -> new Money(row.value1(), Currency.valueOf(row.value2())));
    }

    /**
     * Moves {@code amount} from the Wallet's Main Balance to its Disputed account, committed,
     * without a hold row: for tests of what the Wallet holds, not of the hold itself.
     */
    public void hold(UUID walletId, Money amount) {
        UUID disputed = disputedAccountId(walletId);
        tx.executeWithoutResult(
                status -> {
                    LockedLedgerAccounts locked = ledger.lockWithWholeWallet(walletId, List.of());
                    UUID main = locked.mainBalanceOf(walletId).id();
                    ledger.post(
                            locked,
                            JournalEntry.move(
                                    amount,
                                    main,
                                    disputed,
                                    Instant.now().truncatedTo(ChronoUnit.MICROS)));
                });
    }
}
