package io.github.technoflask.flowpay.wallet.funding.api.dto;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.wallet.api.dto.AmountInput;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * A request to fund the caller's own Wallet.
 *
 * @param amount a decimal string, never a JSON number (ADR-0004)
 * @param currency ISO 4217; only {@code INR} for now
 */
public record FundingRequest(
        @NotNull
                @JsonDeserialize(using = AmountInput.JsonStringOnly.class)
                @Pattern(regexp = AmountInput.PATTERN, message = AmountInput.MESSAGE)
                String amount,
        @NotNull @Pattern(regexp = AmountInput.CURRENCY_PATTERN, message = "must be INR")
                String currency) {

    /** The amount as Money; valid once Bean Validation has passed. */
    public Money money() {
        return Money.parse(amount, Currency.valueOf(currency));
    }
}
