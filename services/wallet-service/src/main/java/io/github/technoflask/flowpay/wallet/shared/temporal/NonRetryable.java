package io.github.technoflask.flowpay.wallet.shared.temporal;

import io.temporal.failure.ApplicationFailure;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Activity failures Temporal must not retry: a broken invariant or a request that can't be served,
 * which would only fail again. Typed from {@code WalletActivityFailures}, so the workflow can tell
 * them apart. Logged here, once, since the workflow sees only the type and message.
 */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class NonRetryable {

    public static ApplicationFailure failure(RuntimeException cause, String type) {
        log.warn("Wallet activity failed, not retryable ({}): {}", type, cause.getMessage());
        return ApplicationFailure.newNonRetryableFailureWithCause(cause.getMessage(), type, cause);
    }

    public static ApplicationFailure failure(String message, String type) {
        log.warn("Wallet activity failed, not retryable ({}): {}", type, message);
        return ApplicationFailure.newNonRetryableFailure(message, type);
    }
}
