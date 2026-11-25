package io.github.technoflask.flowpay.payment.topup.domain;

import java.time.Duration;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The workflow that runs a Top-up, as the request handler sees it (S-19.1): start it or attach to
 * it, and ask it for the {@code client_secret}. Temporal is one adapter; the use cases don't know
 * it.
 */
public interface TopUpSaga {

    /**
     * Starts the Top-up's workflow, or attaches to the one already running with its id, and waits
     * up to {@code wait} for it to have a {@code client_secret} or a refusal.
     */
    StartAnswer startOrAttach(TopUp topUp, Duration wait);

    /**
     * The {@code client_secret} while the workflow is awaiting payment; null before it has one,
     * after payment, or if no workflow runs for the id.
     */
    @Nullable String clientSecret(UUID topUpId);

    /** What the workflow answered within the wait. */
    sealed interface StartAnswer {}

    /** A PaymentIntent exists; the browser confirms it with this secret. */
    record AwaitingPayment(String clientSecret) implements StartAnswer {}

    /** Open Funding refused it, before any PaymentIntent. */
    record Refused(String reason) implements StartAnswer {}

    /** No answer within the wait; the workflow carries on. */
    record StillWorking() implements StartAnswer {}
}
