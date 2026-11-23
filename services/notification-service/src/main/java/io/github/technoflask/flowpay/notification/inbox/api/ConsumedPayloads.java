package io.github.technoflask.flowpay.notification.inbox.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.technoflask.flowpay.notification.inbox.domain.Amount;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * The parts of KYC's and Wallet's public payloads that Notification reads, and nothing more: other
 * fields are ignored, so producers can add fields without breaking it.
 *
 * <p>The type names come from {@code libs/contracts}, the producers' records (ADR-0011). The
 * payloads stay local tolerant readers: they validate only what Notification needs (a Handle that
 * is not one is a poison event), which the contracts' plain records cannot say.
 */
final class ConsumedPayloads {

    static final String KYC_VERIFIED =
            io.github.technoflask.flowpay.contracts.events.kyc.KycVerified.TYPE;
    static final String KYC_REJECTED =
            io.github.technoflask.flowpay.contracts.events.kyc.KycRejected.TYPE;
    static final String WALLET_PROVISIONED =
            io.github.technoflask.flowpay.contracts.events.wallet.WalletProvisioned.TYPE;
    static final String FUNDING_COMPLETED =
            io.github.technoflask.flowpay.contracts.events.wallet.FundingCompleted.TYPE;
    static final String FUNDING_DECLINED =
            io.github.technoflask.flowpay.contracts.events.wallet.FundingDeclined.TYPE;
    static final String TRANSFER_COMPLETED =
            io.github.technoflask.flowpay.contracts.events.wallet.TransferCompleted.TYPE;
    static final String TRANSFER_DECLINED =
            io.github.technoflask.flowpay.contracts.events.wallet.TransferDeclined.TYPE;

    static final String DISPUTE_HOLD_PLACED =
            io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldPlaced.TYPE;
    static final String DISPUTE_HOLD_RELEASED =
            io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldReleased.TYPE;
    static final String DISPUTE_HOLD_FORFEITED =
            io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldForfeited.TYPE;

    /**
     * A plain non-negative decimal with no exponent, at most 12 integer digits, as wallet-service
     * writes amounts (ADR-0004). Anything else is a poison event.
     */
    static final String AMOUNT = "^(0|[1-9][0-9]{0,11})(\\.[0-9]{1,4})?$";

    static final String CURRENCY = "^[A-Z]{3}$";

    /** The Handle's format is wallet-service's (issue #11). */
    static final String HANDLE = "^[a-z0-9.]{3,32}@flowpay$";

    private ConsumedPayloads() {}

    /** A payload with a money amount, read as the {@link Amount} a Notification shows. */
    interface CarriesAmount {
        String amount();

        String currency();

        default Amount shown() {
            return new Amount(new BigDecimal(amount()), currency());
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record KycVerified(@NotNull UUID customerId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record KycRejected(@NotNull UUID customerId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record WalletProvisioned(
            @NotNull UUID customerId, @NotNull @Pattern(regexp = HANDLE) String handle) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record FundingCompleted(
            @NotNull UUID customerId,
            @NotNull @Pattern(regexp = AMOUNT) String amount,
            @NotNull @Pattern(regexp = CURRENCY) String currency)
            implements CarriesAmount {}

    /** {@code reason} is free text here: an unknown one gets the generic message. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record FundingDeclined(
            @NotNull UUID customerId,
            @NotNull @Pattern(regexp = AMOUNT) String amount,
            @NotNull @Pattern(regexp = CURRENCY) String currency,
            String reason)
            implements CarriesAmount {}

    /**
     * {@code note} is the sender's own text, shown as it came: wallet-service bounds it, and a
     * reader that refused a longer one would send a valid Transfer to the DLT.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record TransferCompleted(
            @NotNull UUID senderCustomerId,
            @NotNull @Pattern(regexp = HANDLE) String senderHandle,
            @NotNull UUID recipientCustomerId,
            @NotNull @Pattern(regexp = HANDLE) String recipientHandle,
            @NotNull @Pattern(regexp = AMOUNT) String amount,
            @NotNull @Pattern(regexp = CURRENCY) String currency,
            String note)
            implements CarriesAmount {}

    /**
     * {@code reason} is free text here, already the one the sender may see: an unknown one gets the
     * generic message.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record TransferDeclined(
            @NotNull UUID senderCustomerId,
            @NotNull @Pattern(regexp = HANDLE) String recipientHandle,
            @NotNull @Pattern(regexp = AMOUNT) String amount,
            @NotNull @Pattern(regexp = CURRENCY) String currency,
            String reason)
            implements CarriesAmount {}

    /**
     * The three dispute hold events read alike: what was held, and the top-up it was held for, in
     * one currency.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record DisputeHold(
            @NotNull UUID customerId,
            @NotNull @Pattern(regexp = AMOUNT) String heldAmount,
            @NotNull @Pattern(regexp = CURRENCY) String currency,
            @NotNull @Pattern(regexp = AMOUNT) String fundingAmount,
            @NotNull Instant fundingOpenedAt) {

        Amount held() {
            return new Amount(new BigDecimal(heldAmount), currency);
        }

        Amount topUp() {
            return new Amount(new BigDecimal(fundingAmount), currency);
        }
    }
}
