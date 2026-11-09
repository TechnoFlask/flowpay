package io.github.technoflask.flowpay.notification.inbox.domain;

/**
 * One text-block template per event type. A body is rendered once, when its event is processed, and
 * stored: changing a template here never rewrites what a Customer was already told.
 *
 * <p>Templates never take PII. Events carry none, and the generated Handle is not PII.
 */
final class NotificationTemplates {

    // A closing """ on the text's own line would add a trailing newline.
    private static final String KYC_VERIFIED =
            """
            Your identity is verified. We're setting up your FlowPay Wallet now.""";

    private static final String KYC_REJECTED =
            """
            We couldn't verify your identity. Open KYC in the app to see what you can do \
            next.""";

    private static final String WALLET_PROVISIONED =
            """
            Your Wallet is ready. Your Handle is %s: share it to get paid.""";

    private NotificationTemplates() {}

    static String kycVerified() {
        return KYC_VERIFIED;
    }

    static String kycRejected() {
        return KYC_REJECTED;
    }

    static String walletProvisioned(String handle) {
        return WALLET_PROVISIONED.formatted(handle);
    }
}
