package io.github.technoflask.flowpay.wallet.wallet.domain;

import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A Verified Customer's single Wallet, with its current Handle, status and Limit Tier. Provisioned
 * from {@code KycVerified} (ADR-0003), OPEN; nothing changes it in M2. Its money lives on its
 * Ledger Accounts, never here. Holds no name and no PII.
 */
public record Wallet(
        UUID id,
        UUID customerId,
        Handle handle,
        WalletStatus status,
        LimitTierName limitTier,
        Instant provisionedAt) {

    public Wallet {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(handle, "handle");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(limitTier, "limitTier");
        Objects.requireNonNull(provisionedAt, "provisionedAt");
    }

    /** A new, OPEN Wallet; it has its identity before it is saved (ADR-0005). */
    public static Wallet provision(
            UUID customerId, Handle handle, LimitTierName limitTier, Instant now) {
        return new Wallet(UuidV7.generate(), customerId, handle, WalletStatus.OPEN, limitTier, now);
    }

    /** The same Wallet with another Handle, for when the generated one is taken. */
    public Wallet withHandle(Handle other) {
        return new Wallet(id, customerId, other, status, limitTier, provisionedAt);
    }
}
