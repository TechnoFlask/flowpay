package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.TopUpProperties;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.AwaitingPayment;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.Refused;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.StillWorking;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.payment.topup.tracing.TopUpTracing;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Clock;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Starts a Top-up for {@code POST /v1/top-ups}, or answers a repeat of that request (S-19.1,
 * S-19.2):
 *
 * <ol>
 *   <li>Record the request: insert a CREATED Top-up unless the Customer already used this key. Its
 *       own statement, committed at once, so nothing holds a transaction while we wait below.
 *   <li>A repeat must ask for the same amount; a final Top-up is answered from its row, without
 *       Temporal, which may have forgotten the workflow by now.
 *   <li>Otherwise start the workflow or attach to it, and wait a bounded time for its answer.
 * </ol>
 *
 * <p>Not transactional on purpose: the wait is seconds on wallet-service and Stripe.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class StartTopUp {

    private final TopUpRepository topUps;
    private final TopUpSaga saga;
    private final TopUpProperties properties;
    private final TopUpTracing tracing;
    private final Clock clock;

    /** What the caller is told. */
    public sealed interface Result {
        TopUp topUp();
    }

    /**
     * The Top-up exists and has gone past the refusal point. {@code clientSecret} is set while it
     * can still be paid; null once it can't (paid, funded).
     */
    public record Accepted(TopUp topUp, @Nullable String clientSecret) implements Result {}

    /** Open Funding refused it; no card was charged. */
    public record Refused(TopUp topUp) implements Result {
        public String reason() {
            String reason = topUp.walletDeclineReason();
            if (reason == null) {
                throw new IllegalStateException("Refused Top-up " + topUp.id() + " has no reason");
            }
            return reason;
        }
    }

    /**
     * We couldn't create the PaymentIntent, for a reason that is our fault (S-20.5). No card was
     * charged; a new attempt needs a new key.
     */
    public record Failed(TopUp topUp) implements Result {}

    /** No answer within the wait; the client polls {@code GET /v1/top-ups/{id}}. */
    public record InProgress(TopUp topUp) implements Result {}

    /**
     * @param idempotencyKey already validated as a key
     * @param amount in the currency the client named; Open Funding checks it against the Wallet
     * @throws TopUp.BelowMinimumException if under the minimum
     * @throws IdempotencyKeyReusedException if the key was used for a different amount
     */
    public Result start(UUID customerId, String idempotencyKey, Money amount) {
        TopUp topUp = record(customerId, idempotencyKey, amount);
        if (!topUp.isSameRequestAs(amount)) {
            throw new IdempotencyKeyReusedException(topUp.id());
        }
        if (topUp.state().isPastStart()) {
            return fromRow(topUp);
        }
        return switch (saga.startOrAttach(topUp, properties.startWait())) {
            case AwaitingPayment awaiting -> new Accepted(reload(topUp), awaiting.clientSecret());
            case TopUpSaga.Refused _ -> new Refused(reload(topUp));
            case TopUpSaga.Failed _ -> new Failed(reload(topUp));
            case StillWorking _ -> new InProgress(reload(topUp));
        };
    }

    /** The new CREATED Top-up, or the one this key already made. */
    private TopUp record(UUID customerId, String idempotencyKey, Money amount) {
        TopUp candidate =
                TopUp.create(
                        UuidV7.generate(),
                        customerId,
                        idempotencyKey,
                        amount,
                        Timestamps.now(clock));
        if (topUps.insertIfKeyIsNew(candidate)) {
            tracing.started(candidate.id());
            return candidate;
        }
        // The conflicting insert has committed: ON CONFLICT waited for it.
        return topUps.findByKey(customerId, idempotencyKey)
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Top-up for key " + idempotencyKey + " vanished"));
    }

    /** The answer for a Top-up past its start, the same every time it is asked. */
    private static Result fromRow(TopUp topUp) {
        return switch (topUp.state()) {
            case REFUSED -> new Refused(topUp);
            case FAILED -> new Failed(topUp);
            default -> new Accepted(topUp, null);
        };
    }

    /** The workflow has moved the row while we waited; answer with what it is now. */
    private TopUp reload(TopUp topUp) {
        return topUps.find(topUp.id()).orElseThrow();
    }
}
