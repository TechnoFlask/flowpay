package io.github.technoflask.flowpay.notification.inbox.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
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

    static final String KYC_VERIFIED = io.github.technoflask.flowpay.contracts.kyc.KycVerified.TYPE;
    static final String KYC_REJECTED = io.github.technoflask.flowpay.contracts.kyc.KycRejected.TYPE;
    static final String WALLET_PROVISIONED =
            io.github.technoflask.flowpay.contracts.wallet.WalletProvisioned.TYPE;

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
