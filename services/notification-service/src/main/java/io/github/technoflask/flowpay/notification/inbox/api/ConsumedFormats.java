package io.github.technoflask.flowpay.notification.inbox.api;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The formats consumed payloads are checked against; a payload that fails one is a poison event,
 * sent to the DLT. Notification only prints what it reads, so they are looser than wallet-service's
 * own: any currency, and a Handle only has to be there.
 */
final class ConsumedFormats {

    /**
     * A plain non-negative decimal with no exponent, at most 12 integer digits and four decimals,
     * as wallet-service writes amounts (ADR-0004).
     */
    static final String AMOUNT = "^(0|[1-9][0-9]{0,11})(\\.[0-9]{1,4})?$";

    static final String CURRENCY = "^[A-Z]{3}$";

    /** The longest Handle read; its format is wallet-service's to check. */
    static final int HANDLE_MAX = 255;

    private static final Pattern TWO_DECIMALS = Pattern.compile("[0-9]+\\.[0-9]{2}");

    private ConsumedFormats() {}

    /**
     * Whether the amount has its currency's scale: exactly two decimals for INR, any for another
     * currency, since some have none or three. {@code ₹500.1234} would mean money had gone wrong
     * upstream, so it must not reach a Customer.
     *
     * <p>Either may be missing: bean validation runs this whatever the other checks found, and
     * reports a missing one by itself.
     */
    static boolean hasCurrencyScale(@Nullable String amount, @Nullable String currency) {
        return amount == null || !"INR".equals(currency) || TWO_DECIMALS.matcher(amount).matches();
    }
}
