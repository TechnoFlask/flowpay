package io.github.technoflask.flowpay.payment.topup.api.dto;

import io.github.technoflask.flowpay.payment.topup.domain.ManualSettlement;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * How an operator paid the Customer back outside Stripe.
 *
 * @param reference the payment's own reference, such as the bank transfer's; stored trimmed
 */
public record ManualSettlementRequest(@NotBlank @Size(max = 100) String reference) {

    /**
     * @param settledBy the operator, from their token, never from the body
     */
    public ManualSettlement by(UUID settledBy) {
        return new ManualSettlement(settledBy, reference.strip());
    }
}
