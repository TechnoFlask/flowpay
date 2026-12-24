package io.github.technoflask.flowpay.payment.stripe;

import com.stripe.exception.AuthenticationException;
import com.stripe.exception.IdempotencyException;
import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.StripeException;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * How every call to Stripe maps its errors, whichever port it serves: a request Stripe refuses
 * outright → the port's own "rejected" exception (never retried); anything else → {@link
 * StripeUnavailableException} (transient, Temporal retries).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class StripeCalls {

    /** One request to Stripe. */
    @FunctionalInterface
    public interface StripeCall<T> {
        T send() throws StripeException;
    }

    /** Builds the port's exception for a request Stripe refused. */
    @FunctionalInterface
    public interface Rejection {
        RuntimeException of(@Nullable String message, @Nullable Exception cause);
    }

    public static <T> T call(
            StripeProperties properties, StripeCall<T> request, Rejection rejected) {
        if (!properties.isConfigured()) {
            throw rejected.of("Stripe is not configured (flowpay.stripe.secret-key)", null);
        }
        try {
            return request.send();
        } catch (InvalidRequestException | AuthenticationException | IdempotencyException e) {
            // Stripe refused the request itself (AuthenticationException covers a bad key and
            // PermissionException); the same request would be refused again.
            throw rejected.of(e.getMessage(), e);
        } catch (StripeException e) {
            // Network, rate limit, Stripe's own 5xx: transient, retried by Temporal.
            throw new StripeUnavailableException(e);
        }
    }

    /** A transient Stripe failure, unchecked so the activity propagates it for a retry. */
    public static final class StripeUnavailableException extends RuntimeException {

        StripeUnavailableException(StripeException cause) {
            super("Stripe is unavailable: " + cause.getMessage(), cause);
        }
    }
}
