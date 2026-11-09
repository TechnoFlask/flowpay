package io.github.technoflask.flowpay.wallet.wallet.domain;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A Wallet's payment address, e.g. {@code lucky.comet.04217@flowpay}. Unique for ever: a Handle
 * that has been used is never reassigned (the {@code handle} table keeps retired ones).
 */
public record Handle(String value) {

    /** Same rule as {@code ck_handle_format}. */
    static final Pattern FORMAT = Pattern.compile("^[a-z0-9.]{3,32}@flowpay$");

    public Handle {
        Objects.requireNonNull(value, "value");
        if (!FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("Not a Handle: " + value);
        }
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
