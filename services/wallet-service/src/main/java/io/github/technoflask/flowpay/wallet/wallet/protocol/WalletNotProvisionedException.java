package io.github.technoflask.flowpay.wallet.wallet.protocol;

/**
 * The caller has no Wallet yet: their KYC is not Verified, or provisioning has not run. Thrown by
 * {@link FindWallet#provisionedFor} for every money movement the caller starts (a Funding, a
 * Transfer), never recorded: it clears once the Wallet exists, so a retry with the same idempotency
 * key then runs afresh.
 *
 * <p>Answered everywhere by {@link
 * io.github.technoflask.flowpay.wallet.shared.api.WalletProblems#notProvisioned}.
 */
public class WalletNotProvisionedException extends RuntimeException {

    public WalletNotProvisionedException() {
        super("The caller has no Wallet");
    }
}
