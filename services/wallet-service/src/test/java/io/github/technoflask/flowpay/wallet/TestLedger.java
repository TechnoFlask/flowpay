package io.github.technoflask.flowpay.wallet;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.protocol.PostToLedger;
import io.github.technoflask.flowpay.wallet.ledger.protocol.ReadLedger;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The Ledger as tests read it, each call committed on its own: balances through {@link ReadLedger},
 * and account ids through {@link PostToLedger}, which only runs inside a transaction.
 */
@Component
@RequiredArgsConstructor
public class TestLedger {

    private final ReadLedger read;
    private final PostToLedger post;
    private final TransactionTemplate tx;

    public Money mainBalance(UUID walletId) {
        return read.mainBalance(walletId);
    }

    public Money held(UUID walletId, Currency currency) {
        return read.held(walletId, currency);
    }

    public UUID mainBalanceId(UUID walletId) {
        return Objects.requireNonNull(tx.execute(status -> post.mainBalanceId(walletId)));
    }

    public UUID systemAccountId(LedgerAccountKind kind, Currency currency) {
        return Objects.requireNonNull(tx.execute(status -> post.systemAccountId(kind, currency)));
    }
}
