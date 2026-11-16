package io.github.technoflask.flowpay.wallet.ledger.domain;

import io.github.technoflask.flowpay.money.Money;
import java.util.Objects;
import java.util.UUID;

/**
 * A signed amount on one Ledger Account within a Journal Entry: positive adds to the account's
 * balance, negative takes from it.
 */
public record Posting(UUID ledgerAccountId, Money amount) {

    public Posting {
        Objects.requireNonNull(ledgerAccountId, "ledgerAccountId");
        Objects.requireNonNull(amount, "amount");
        // ck_posting_amount_non_zero
        if (amount.isZero()) {
            throw new IllegalArgumentException("A Posting moves money; its amount is never zero");
        }
    }
}
