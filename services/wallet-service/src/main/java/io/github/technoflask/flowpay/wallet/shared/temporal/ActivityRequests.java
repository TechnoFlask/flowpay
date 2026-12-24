package io.github.technoflask.flowpay.wallet.shared.temporal;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Reading an activity request into domain values, as its own step before the use case runs. Only
 * this step's {@link IllegalArgumentException} means the request itself is bad (non-retryable); the
 * same exception thrown later, inside the use case's transaction, is a bug or a broken invariant,
 * and propagates so Temporal retries it and it shows up.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ActivityRequests {

    /**
     * The parsed request.
     *
     * @param invalidType the {@code WalletActivityFailures} type for a request that doesn't parse
     * @throws io.temporal.failure.ApplicationFailure non-retryable, if parsing throws {@link
     *     IllegalArgumentException}
     */
    public static <T> T parse(Supplier<T> parsing, String invalidType) {
        try {
            return parsing.get();
        } catch (IllegalArgumentException e) {
            throw NonRetryable.failure(e, invalidType);
        }
    }

    /**
     * A positive amount in a known currency, as the activity contracts carry it.
     *
     * @throws IllegalArgumentException if the currency is unknown, the amount doesn't parse, has
     *     more decimals than the currency allows, or is not positive
     */
    public static Money positiveAmount(String amount, String currency) {
        Money money = Money.parse(amount, Currency.valueOf(currency));
        if (!money.isPositive()) {
            throw new IllegalArgumentException("The amount is positive, not " + money);
        }
        return money;
    }
}
