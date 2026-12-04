package io.github.technoflask.flowpay.notification.inbox.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * An amount as a Notification shows it: a tolerant reading of the decimal strings that events carry
 * (ADR-0004). It only displays, so it takes any ISO currency; {@code libs/money}'s {@code Money}
 * knows FlowPay's own, and would refuse an event in a new one.
 *
 * <p>INR is shown the Indian way: {@code ₹1,50,000.00}, the last three digits grouped, then pairs.
 * Any other currency as {@code 1500.00 XYZ}, so a new currency renders before it gets a symbol.
 *
 * @param value non-negative, as the event sent it (its scale is kept: {@code 500.00} stays so)
 * @param currency ISO 4217
 */
public record Amount(BigDecimal value, String currency) {

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    public Amount {
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(currency, "currency");
        if (value.signum() < 0) {
            throw new IllegalArgumentException("A shown amount is never negative");
        }
        if (!CURRENCY.matcher(currency).matches()) {
            throw new IllegalArgumentException("Not an ISO 4217 code: " + currency);
        }
    }

    public String display() {
        if (!"INR".equals(currency)) {
            return value.toPlainString() + " " + currency;
        }
        String plain = value.toPlainString();
        int point = plain.indexOf('.');
        String whole = point < 0 ? plain : plain.substring(0, point);
        String fraction = point < 0 ? "" : plain.substring(point);
        return "₹" + indianGrouping(whole) + fraction;
    }

    /** {@code 12345678} → {@code 1,23,45,678}. */
    private static String indianGrouping(String digits) {
        if (digits.length() <= 3) {
            return digits;
        }
        String lastThree = digits.substring(digits.length() - 3);
        String rest = digits.substring(0, digits.length() - 3);
        StringBuilder grouped = new StringBuilder();
        int firstPair = rest.length() % 2;
        if (firstPair > 0) {
            grouped.append(rest, 0, firstPair).append(',');
        }
        for (int i = firstPair; i < rest.length(); i += 2) {
            grouped.append(rest, i, i + 2).append(',');
        }
        return grouped.append(lastThree).toString();
    }
}
