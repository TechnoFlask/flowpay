package io.github.technoflask.flowpay.wallet.funding.usecase;

/**
 * The Customer has no Wallet yet (KYC not Verified, or provisioning still on its way). Thrown, not
 * returned: nothing was decided, so nothing is committed, and an idempotent retry once the Wallet
 * exists runs afresh instead of replaying a 404.
 */
public class WalletNotFoundException extends RuntimeException {

    WalletNotFoundException() {
        super("The Customer has no Wallet");
    }
}
