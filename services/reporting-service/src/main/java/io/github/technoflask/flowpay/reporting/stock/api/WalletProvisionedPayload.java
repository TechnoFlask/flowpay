package io.github.technoflask.flowpay.reporting.stock.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * The part of wallet-service's {@code WalletProvisioned} that the Wallet count needs: the Wallet's
 * id, so one Wallet is one row however many events name it. A random UUID that names no person
 * (ADR-0014); the Customer ID and the Handle are ignored when deserializing. A local tolerant
 * reader of the producer's record in {@code libs/contracts} (ADR-0011); one that fails validation
 * is a poison event, sent to the DLT.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record WalletProvisionedPayload(@NotNull UUID walletId) {

    /** The version of the event this reads. */
    static final int VERSION = 1;
}
