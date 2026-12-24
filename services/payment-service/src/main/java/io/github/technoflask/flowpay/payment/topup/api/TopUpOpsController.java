package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.topup.api.dto.ManualSettlementRequest;
import io.github.technoflask.flowpay.payment.topup.api.dto.TopUpResponse;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.usecase.RecoverTopUp;
import io.github.technoflask.flowpay.payment.topup.usecase.RetryTopUpRefund;
import io.github.technoflask.flowpay.payment.topup.usecase.SettleTopUpManually;
import io.github.technoflask.flowpay.payment.topup.usecase.SettleTopUpManually.RefundedAtProvider;
import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.authz.Ops;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The {@code ops} endpoints for a Top-up that needs a human: retry a refund its workflow holds,
 * record that the Customer was paid back outside Stripe, or recover one whose workflow died. Not
 * {@code @Idempotent}: each is safe to repeat by itself.
 *
 * <p>Each answers 404 for no such Top-up, 403 {@code PAYMENT_OPS_ONLY} without the role, and 503 if
 * the workflow engine (or Stripe, for a settlement) can't be reached: nothing was done.
 */
@RestController
@RequestMapping(Ops.PATH_PREFIX + "/top-ups/{id}")
@RequiredArgsConstructor
class TopUpOpsController {

    /** Settling only applies to a Top-up whose refund failed or is held. */
    static final String NOT_SETTLEABLE = "PAYMENT_TOP_UP_NOT_SETTLEABLE";

    /** Settled before, with another payment's reference. */
    static final String SETTLED_OTHERWISE = "PAYMENT_TOP_UP_SETTLED_OTHERWISE";

    /** Stripe already returned the money, or is returning it. */
    static final String REFUNDED_AT_PROVIDER = "PAYMENT_TOP_UP_REFUNDED_AT_PROVIDER";

    /** Only a held refund can be retried. */
    static final String NOT_NEEDING_ATTENTION = "PAYMENT_TOP_UP_NOT_NEEDING_ATTENTION";

    /** Only a Top-up whose workflow died can be recovered. */
    static final String NOT_RECOVERABLE = "PAYMENT_TOP_UP_NOT_RECOVERABLE";

    private final SettleTopUpManually settle;
    private final RetryTopUpRefund retry;
    private final RecoverTopUp recover;

    /**
     * 200 with the Top-up, now REFUNDED_MANUALLY (also on a repeat with the same reference); 409
     * {@value #SETTLED_OTHERWISE} with a different one, {@value #REFUNDED_AT_PROVIDER} if Stripe
     * has a refund that succeeded or is pending, {@value #NOT_SETTLEABLE} for any other state.
     */
    @PostMapping("/manual-settlement")
    ResponseEntity<?> settle(
            @CurrentCustomerId UUID operatorId,
            @PathVariable UUID id,
            @Valid @RequestBody ManualSettlementRequest request) {
        return switch (settle.settle(id, request.by(operatorId))) {
            case SettleTopUpManually.Settled settled -> ok(settled.topUp());
            case SettleTopUpManually.NotFound _ -> notFound();
            case SettleTopUpManually.SettledOtherwise _ ->
                    conflict(
                            SETTLED_OTHERWISE,
                            "This Top-up was already settled with another payment. If you paid the"
                                    + " Customer now, they may have been paid twice.");
            case RefundedAtProvider refunded ->
                    conflict(REFUNDED_AT_PROVIDER, refundedAtProvider(refunded));
            case SettleTopUpManually.NotSettleable other ->
                    conflict(
                            NOT_SETTLEABLE,
                            "Only a Top-up whose refund failed or is held for an operator can be"
                                    + " settled by hand; this one is "
                                    + other.topUp().state()
                                    + ".");
        };
    }

    /**
     * 200 with the Top-up as the retry left it (REFUNDING, or held again if it broke at once); 409
     * {@value #NOT_NEEDING_ATTENTION} if no refund is held.
     */
    @PostMapping("/refund-retry")
    ResponseEntity<?> retry(@PathVariable UUID id) {
        return switch (retry.retry(id)) {
            case RetryTopUpRefund.Retried retried -> ok(retried.topUp());
            case RetryTopUpRefund.NotFound _ -> notFound();
            case RetryTopUpRefund.NotNeedingAttention other ->
                    conflict(
                            NOT_NEEDING_ATTENTION,
                            "Only a refund held for an operator can be retried; this Top-up is "
                                    + other.topUp().state()
                                    + ".");
        };
    }

    /**
     * 202 with the Top-up as it was: its workflow runs again and moves it on in the background; 409
     * {@value #NOT_RECOVERABLE} if its workflow didn't die.
     */
    @PostMapping("/recover")
    ResponseEntity<?> recover(@PathVariable UUID id) {
        return switch (recover.recover(id)) {
            case RecoverTopUp.Recovering recovering ->
                    ResponseEntity.accepted().body(TopUpResponse.of(recovering.topUp(), null));
            case RecoverTopUp.NotFound _ -> notFound();
            case RecoverTopUp.NotRecoverable other ->
                    conflict(
                            NOT_RECOVERABLE,
                            "Only a Top-up whose workflow failed or was terminated can be"
                                    + " recovered; this one is "
                                    + other.topUp().state()
                                    + " and its workflow is running, finished or forgotten.");
        };
    }

    /** What to do instead of paying by hand: a held refund's retry adopts the one Stripe has. */
    private static String refundedAtProvider(RefundedAtProvider refunded) {
        String has = "Stripe already has refund " + refunded.refundId() + " for this Top-up. ";
        return refunded.topUp().state() == TopUpState.REFUND_FAILED
                ? has
                        + "Don't pay the Customer by hand: Stripe has paid them, or is paying them."
                        + " The Top-up stays REFUND_FAILED here."
                : has + "Don't pay the Customer by hand; use refund-retry, which adopts it.";
    }

    private static ResponseEntity<?> ok(TopUp topUp) {
        return ResponseEntity.ok(TopUpResponse.of(topUp, null));
    }

    private static ResponseEntity<?> notFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Problems.notFound());
    }

    private static ResponseEntity<?> conflict(String code, String detail) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Problems.of(HttpStatus.CONFLICT, code, detail));
    }
}
