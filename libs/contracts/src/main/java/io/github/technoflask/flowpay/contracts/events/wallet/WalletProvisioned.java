package io.github.technoflask.flowpay.contracts.events.wallet;

import java.util.Objects;
import java.util.UUID;

/**
 * Payload of {@code flowpay.wallet.WalletProvisioned} v1, on topic {@code flowpay.wallet.wallet},
 * keyed by the Wallet id (also {@code ce_subject}). notification-service tells the Customer their
 * Wallet is ready. A generated Handle is not PII (#6 wallet schema session).
 *
 * @param handle the Wallet's current Handle, e.g. {@code lucky.comet.04217@flowpay}
 */
public record WalletProvisioned(UUID walletId, UUID customerId, String handle) {

    public static final String TYPE = "flowpay.wallet.WalletProvisioned";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.wallet.wallet";

    public static final int VERSION = 1;

    public WalletProvisioned {
        Objects.requireNonNull(walletId, "walletId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(handle, "handle");
    }
}
