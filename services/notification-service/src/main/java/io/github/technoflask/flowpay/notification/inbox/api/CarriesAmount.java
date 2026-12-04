package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.notification.inbox.domain.Amount;
import jakarta.validation.constraints.AssertTrue;
import java.math.BigDecimal;

/** A payload with one money amount, read as the {@link Amount} a Notification shows. */
interface CarriesAmount {

    String amount();

    String currency();

    default Amount shown() {
        return new Amount(new BigDecimal(amount()), currency());
    }

    @AssertTrue(message = "must have its currency's scale")
    default boolean isAmountScaled() {
        return ConsumedFormats.hasCurrencyScale(amount(), currency());
    }
}
