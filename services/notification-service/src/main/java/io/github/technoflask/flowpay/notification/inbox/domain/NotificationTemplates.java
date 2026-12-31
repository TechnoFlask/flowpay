package io.github.technoflask.flowpay.notification.inbox.domain;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * One text-block template per event type. A body is rendered once, when its event is processed, and
 * stored: changing a template here never rewrites what a Customer was already told.
 *
 * <p>Templates never take PII from FlowPay's side. Events carry none, and the generated Handle is
 * not PII. A Transfer's note is the exception in kind: it is what the sender chose to write to the
 * recipient, shown to both as written.
 *
 * <p>A dispute hold's messages never say who disputed or why: the Wallet's owner isn't always the
 * one who did (a stolen card's owner disputes; the Wallet is the thief's). They name the top-up by
 * its amount and date, so an honest Customer can tell which payment it was.
 */
public final class NotificationTemplates {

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

    private static final String TOP_UP_REFUNDED =
            """
            We've returned %s to your card. Your bank may take a few days to show it.""";

    private static final String TRANSFER_SENT =
            """
            You sent %s to %s.%s""";

    private static final String TRANSFER_RECEIVED =
            """
            %s sent you %s.%s""";

    private static final String TRANSFER_DECLINED =
            """
            We couldn't send %s to %s%s""";

    private static final String DISPUTE_HOLD_PLACED =
            """
            Your %s top-up of %s was disputed with the card's bank. We've held %s of your Wallet \
            until it's resolved.""";

    private static final String DISPUTE_HOLD_RELEASED =
            """
            The dispute on your %s top-up of %s is resolved. %s is back in your Main Balance.""";

    private static final String DISPUTE_HOLD_FORFEITED =
            """
            The dispute on your %s top-up of %s is closed. The %s we held has gone back to the \
            card.""";

    /** A top-up's date as the Customer knows it: FlowPay is INR-only, so India's time zone. */
    private static final DateTimeFormatter TOP_UP_DATE =
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
                    .withZone(ZoneId.of("Asia/Kolkata"));

    private NotificationTemplates() {}

    public static String kycVerified() {
        return KYC_VERIFIED;
    }

    public static String kycRejected() {
        return KYC_REJECTED;
    }

    public static String walletProvisioned(String handle) {
        return WALLET_PROVISIONED.formatted(handle);
    }

    public static String fundingCompleted(Amount amount) {
        return FUNDING_COMPLETED.formatted(amount.display());
    }

    /**
     * @param reason the owner-facing reason from {@code FundingDeclined}; one this version does not
     *     know gets the message without a reason, so a new reason never breaks the consumer
     */
    public static String fundingDeclined(Amount amount, @Nullable String reason) {
        String because =
                switch (reason) {
                    case "WALLET_NOT_OPEN" -> ": your Wallet is not open.";
                    case "WALLET_BALANCE_CAP_EXCEEDED" ->
                            ": it would take your Wallet over its Balance Cap.";
                    case null, default -> ".";
                };
        return FUNDING_DECLINED.formatted(amount.display(), because);
    }

    public static String topUpRefunded(Amount amount) {
        return TOP_UP_REFUNDED.formatted(amount.display());
    }

    public static String transferSent(
            Amount amount, String recipientHandle, @Nullable String note) {
        return TRANSFER_SENT.formatted(amount.display(), recipientHandle, noteSuffix(note));
    }

    public static String transferReceived(
            Amount amount, String senderHandle, @Nullable String note) {
        return TRANSFER_RECEIVED.formatted(senderHandle, amount.display(), noteSuffix(note));
    }

    /**
     * @param reason the sender-facing reason from {@code TransferDeclined}, never a precise
     *     recipient-side one; one this version does not know gets the message without a reason
     */
    public static String transferDeclined(
            Amount amount, String recipientHandle, @Nullable String reason) {
        String because =
                switch (reason) {
                    case "WALLET_INSUFFICIENT_MAIN_BALANCE" ->
                            ": your Main Balance is less than the amount.";
                    case "WALLET_TRANSFER_MAXIMUM_EXCEEDED" ->
                            ": it is more than a single Transfer may carry.";
                    case "WALLET_OUTFLOW_LIMIT_EXCEEDED" ->
                            ": it would take you over your Outflow Limit.";
                    case "WALLET_SENDER_NOT_OPEN" -> ": your Wallet is not open.";
                    case "WALLET_RECIPIENT_CANNOT_RECEIVE" -> ": the recipient can't receive it.";
                    case null, default -> ".";
                };
        return TRANSFER_DECLINED.formatted(amount.display(), recipientHandle, because);
    }

    public static String disputeHoldPlaced(Amount held, Amount topUp, Instant topUpOpenedAt) {
        return DISPUTE_HOLD_PLACED.formatted(
                topUp.display(), TOP_UP_DATE.format(topUpOpenedAt), held.display());
    }

    public static String disputeHoldReleased(Amount held, Amount topUp, Instant topUpOpenedAt) {
        return DISPUTE_HOLD_RELEASED.formatted(
                topUp.display(), TOP_UP_DATE.format(topUpOpenedAt), held.display());
    }

    public static String disputeHoldForfeited(Amount held, Amount topUp, Instant topUpOpenedAt) {
        return DISPUTE_HOLD_FORFEITED.formatted(
                topUp.display(), TOP_UP_DATE.format(topUpOpenedAt), held.display());
    }

    private static String noteSuffix(@Nullable String note) {
        return note == null || note.isBlank() ? "" : " Note: \"" + note + "\"";
    }
}
