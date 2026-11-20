package io.github.technoflask.flowpay.payment.topup.api.dto;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.api.AmountInput;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * A request to top up the caller's Wallet by card. Shaped like a Transfer's amount, for the same
 * reason: the client states the currency, and wallet-service, the only record of the Wallet's
 * currency, checks it (row 0.29). payment-service keeps no copy of it.
 *
 * @param amount a decimal string, never a JSON number (ADR-0004); at least the currency's minimum,
 *     checked by the use case
 * @param currency ISO 4217, one FlowPay holds ({@code INR} for now)
 */
public record TopUpRequest(
        @NotNull
                @JsonDeserialize(using = AmountInput.JsonStringOnly.class)
                @Pattern(regexp = AmountInput.PATTERN, message = AmountInput.MESSAGE)
                String amount,
        @NotNull @Pattern(regexp = AmountInput.CURRENCY_PATTERN, message = "must be INR")
                String currency) {

    public Money money() {
        return Money.parse(amount, Currency.valueOf(currency));
    }
}
