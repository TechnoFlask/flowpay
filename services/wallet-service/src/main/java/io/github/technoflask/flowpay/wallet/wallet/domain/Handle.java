package io.github.technoflask.flowpay.wallet.wallet.domain;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A Wallet's payment address, e.g. {@code lucky.comet.04217@flowpay}. Unique for ever: a Handle
 * that has been used is never reassigned (the {@code handle} table keeps retired ones).
 */
public record Handle(String value) {

    /** Same rule as {@code ck_handle_format}. */
    public static final String FORMAT_REGEX = "^[a-z0-9.]{3,32}@flowpay$";

    static final Pattern FORMAT = Pattern.compile(FORMAT_REGEX);

    public Handle {
        Objects.requireNonNull(value, "value");
        if (!FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("Not a Handle: " + value);
        }
    }

    /**
     * A Handle as a Customer typed it: surrounding spaces dropped and lowercased, so {@code "
     * Lucky.Comet.04217@FlowPay "} finds {@code lucky.comet.04217@flowpay}, as payment addresses
     * usually ignore case. The {@code @flowpay} part stays required.
     *
     * @throws IllegalArgumentException if it is not a Handle even then
     */
    public static Handle fromInput(String input) {
        Objects.requireNonNull(input, "input");
        return new Handle(input.strip().toLowerCase(Locale.ROOT));
    }

    /** {@code <adjective>.<noun>.<5 digits, zero-padded>@flowpay}. */
    static Handle of(String adjective, String noun, int number) {
        if (number < 0 || number > 99_999) {
            throw new IllegalArgumentException("The number has 5 digits: " + number);
        }
        return new Handle("%s.%s.%05d@flowpay".formatted(adjective, noun, number));
    }

    @Override
    public String toString() {
        return value;
    }
}
