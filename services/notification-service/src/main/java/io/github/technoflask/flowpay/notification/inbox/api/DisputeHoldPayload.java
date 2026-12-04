package io.github.technoflask.flowpay.notification.inbox.api;

import static io.github.technoflask.flowpay.notification.inbox.api.ConsumedFormats.AMOUNT;
import static io.github.technoflask.flowpay.notification.inbox.api.ConsumedFormats.CURRENCY;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.technoflask.flowpay.notification.inbox.domain.Amount;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * The part of wallet-service's {@code DisputeHoldPlaced}, {@code DisputeHoldReleased} and {@code
 * DisputeHoldForfeited} that Notification reads: the three share it, and the event's type says how
 * the hold stands. A local tolerant reader of the producer's records in {@code libs/contracts}
 * (ADR-0011); one that fails validation is a poison event, sent to the DLT.
 *
 * @param heldAmount what the dispute held back from the Main Balance
 * @param currency of both amounts
 * @param fundingAmount what the disputed top-up brought in
 * @param fundingOpenedAt when the top-up started
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record DisputeHoldPayload(
        @NotNull UUID customerId,
        @NotNull @Pattern(regexp = AMOUNT) String heldAmount,
        @NotNull @Pattern(regexp = CURRENCY) String currency,
        @NotNull @Pattern(regexp = AMOUNT) String fundingAmount,
        @NotNull Instant fundingOpenedAt) {

    /** The version of the events this reads. */
    static final int VERSION = 1;

    Amount held() {
        return new Amount(new BigDecimal(heldAmount), currency);
    }

    Amount topUp() {
        return new Amount(new BigDecimal(fundingAmount), currency);
    }

    @AssertTrue(message = "must have its currency's scale")
    public boolean isHeldAmountScaled() {
        return ConsumedFormats.hasCurrencyScale(heldAmount, currency);
    }

    @AssertTrue(message = "must have its currency's scale")
    public boolean isFundingAmountScaled() {
        return ConsumedFormats.hasCurrencyScale(fundingAmount, currency);
    }
}
