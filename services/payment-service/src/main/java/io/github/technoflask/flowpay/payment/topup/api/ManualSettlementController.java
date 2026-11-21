package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.topup.api.dto.TopUpResponse;
import io.github.technoflask.flowpay.payment.topup.usecase.SettleTopUpManually;
import io.github.technoflask.flowpay.platform.Problems;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The {@code ops} endpoint for a failed refund paid back outside Stripe (S-21.9). Not
 * {@code @Idempotent}: it moves no money, and a repeat answers the same 200.
 */
@RestController
@RequiredArgsConstructor
class ManualSettlementController {

    /** Settling only applies to a Top-up whose refund failed. */
    static final String NOT_REFUND_FAILED = "PAYMENT_TOP_UP_NOT_REFUND_FAILED";

    private final SettleTopUpManually settle;

    /**
     * 200 with the Top-up, now REFUNDED_MANUALLY (also on a repeat); 404 for no such Top-up; 409
     * {@value #NOT_REFUND_FAILED} for any other state; 403 {@code PAYMENT_OPS_ONLY} without the
     * role.
     */
    @PostMapping("/v1/top-ups/{id}/manual-settlement")
    ResponseEntity<?> settle(@PathVariable UUID id) {
        return switch (settle.settle(id)) {
            case SettleTopUpManually.Settled settled ->
                    ResponseEntity.ok(TopUpResponse.of(settled.topUp(), null));
            case SettleTopUpManually.NotFound _ ->
                    ResponseEntity.status(HttpStatus.NOT_FOUND).body(Problems.notFound());
            case SettleTopUpManually.NotRefundFailed other ->
                    ResponseEntity.status(HttpStatus.CONFLICT)
                            .body(
                                    Problems.of(
                                            HttpStatus.CONFLICT,
                                            NOT_REFUND_FAILED,
                                            "Only a Top-up whose refund failed can be settled by"
                                                    + " hand; this one is "
                                                    + other.topUp().state()
                                                    + "."));
        };
    }
}
