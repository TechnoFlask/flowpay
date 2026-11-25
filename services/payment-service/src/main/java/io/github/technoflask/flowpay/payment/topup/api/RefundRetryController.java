package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.topup.api.dto.TopUpResponse;
import io.github.technoflask.flowpay.payment.topup.usecase.RetryTopUpRefund;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.authz.Ops;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The {@code ops} endpoint that retries a refund held REFUND_NEEDS_ATTENTION, once its cause is
 * fixed (S-21.14). Not {@code @Idempotent}: the refund it reruns is idempotent on the Top-up id,
 * and a repeat finds nothing held, so it answers 409.
 */
@RestController
@RequiredArgsConstructor
class RefundRetryController {

    /** Only a held refund can be retried. */
    static final String NOT_NEEDING_ATTENTION = "PAYMENT_TOP_UP_NOT_NEEDING_ATTENTION";

    private final RetryTopUpRefund retry;

    /**
     * 200 with the Top-up as the retry left it (REFUNDING, or held again if it broke at once); 404
     * for no such Top-up; 409 {@value #NOT_NEEDING_ATTENTION} if no refund is held; 403 {@code
     * PAYMENT_OPS_ONLY} without the role; 503 if the workflow can't be reached.
     */
    @PostMapping(Ops.PATH_PREFIX + "/top-ups/{id}/refund-retry")
    ResponseEntity<?> retry(@PathVariable UUID id) {
        return switch (retry.retry(id)) {
            case RetryTopUpRefund.Retried retried ->
                    ResponseEntity.ok(TopUpResponse.of(retried.topUp(), null));
            case RetryTopUpRefund.NotFound _ ->
                    ResponseEntity.status(HttpStatus.NOT_FOUND).body(Problems.notFound());
            case RetryTopUpRefund.NotNeedingAttention other ->
                    ResponseEntity.status(HttpStatus.CONFLICT)
                            .body(
                                    Problems.of(
                                            HttpStatus.CONFLICT,
                                            NOT_NEEDING_ATTENTION,
                                            "Only a refund held for an operator can be retried;"
                                                    + " this Top-up is "
                                                    + other.topUp().state()
                                                    + "."));
        };
    }
}
