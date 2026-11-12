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

    private static final String FUNDING_COMPLETED =
            """
            %s was added to your Wallet.""";

    private static final String FUNDING_DECLINED =
            """
            We couldn't add %s to your Wallet%s""";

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

    static String fundingCompleted(Amount amount) {
        return FUNDING_COMPLETED.formatted(amount.display());
    }

    /**
     * @param reason the owner-facing reason from {@code FundingDeclined}; one this version does not
     *     know gets the message without a reason, so a new reason never breaks the consumer
     */
    static String fundingDeclined(Amount amount, String reason) {
        String because =
                switch (reason) {
                    case "WALLET_NOT_OPEN" -> ": your Wallet is not open.";
                    case "WALLET_BALANCE_CAP_EXCEEDED" ->
                            ": it would take your Wallet over its Balance Cap.";
                    case null, default -> ".";
                };
        return FUNDING_DECLINED.formatted(amount.display(), because);
    }
}
