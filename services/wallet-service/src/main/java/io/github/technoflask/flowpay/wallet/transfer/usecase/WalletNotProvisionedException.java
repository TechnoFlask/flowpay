package io.github.technoflask.flowpay.wallet.transfer.usecase;

/**
 * The caller has no Wallet yet: their KYC is not Verified, or provisioning has not run. Not a
 * Transfer; it clears once the Wallet exists, so a retry with the same key can then send.
 */
public class WalletNotProvisionedException extends RuntimeException {

    public WalletNotProvisionedException() {
        super("The caller has no Wallet");
    }
}
