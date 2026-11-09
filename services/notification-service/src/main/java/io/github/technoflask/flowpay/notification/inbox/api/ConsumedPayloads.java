package io.github.technoflask.flowpay.notification.inbox.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

/**
 * The parts of KYC's and Wallet's public payloads that Notification reads, and nothing more: other
 * fields are ignored, so producers can add fields without breaking it.
 *
 * <p>Interim: replace with the {@code libs/contracts} records once issues #10 and #11 publish them
 * (ADR-0011).
 */
final class ConsumedPayloads {

    static final String KYC_VERIFIED = "flowpay.kyc.KycVerified";
    static final String KYC_REJECTED = "flowpay.kyc.KycRejected";
    static final String WALLET_PROVISIONED = "flowpay.wallet.WalletProvisioned";

    private ConsumedPayloads() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record KycVerified(@NotNull UUID customerId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record KycRejected(@NotNull UUID customerId) {}

    /** The Handle's format is wallet-service's (issue #11). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record WalletProvisioned(
            @NotNull UUID customerId,
            @NotNull @Pattern(regexp = "^[a-z0-9.]{3,32}@flowpay$") String handle) {}
}
