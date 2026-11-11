package io.github.technoflask.flowpay.wallet.wallet.api;

import io.github.technoflask.flowpay.wallet.ledger.domain.Money;

/**
 * An amount as the API shows it (ADR-0004): a plain decimal string in the currency's scale, never a
 * JSON number, and its ISO 4217 currency. {@code {"amount": "1500.00", "currency": "INR"}}.
 */
public record MoneyResponse(String amount, String currency) {

    public static MoneyResponse of(Money money) {
        return new MoneyResponse(money.toPlainString(), money.currency().name());
    }
}
