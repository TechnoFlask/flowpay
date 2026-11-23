package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.topup.api.dto.TopUpResponse;
import io.github.technoflask.flowpay.payment.topup.usecase.SettleTopUpManually;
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
 * The {@code ops} endpoint for a refund that didn't happen, paid back outside Stripe: a failed one
 * (S-21.9) or one held for an operator (S-21.14). Not {@code @Idempotent}: it moves no money, and a
 * repeat answers the same 200.
 */
@RestController
@RequiredArgsConstructor
class ManualSettlementController {

    /** Settling only applies to a Top-up whose refund failed or is held. */
    static final String NOT_SETTLEABLE = "PAYMENT_TOP_UP_NOT_SETTLEABLE";

    private final SettleTopUpManually settle;

    /**
     * 200 with the Top-up, now REFUNDED_MANUALLY (also on a repeat); 404 for no such Top-up; 409
     * {@value #NOT_SETTLEABLE} for any other state; 403 {@code PAYMENT_OPS_ONLY} without the role;
     * 503 if a held refund's workflow can't be reached.
     */
    @PostMapping(Ops.PATH_PREFIX + "/top-ups/{id}/manual-settlement")
    ResponseEntity<?> settle(@PathVariable UUID id) {
        return switch (settle.settle(id)) {
            case SettleTopUpManually.Settled settled ->
                    ResponseEntity.ok(TopUpResponse.of(settled.topUp(), null));
            case SettleTopUpManually.NotFound _ ->
                    ResponseEntity.status(HttpStatus.NOT_FOUND).body(Problems.notFound());
            case SettleTopUpManually.NotSettleable other ->
                    ResponseEntity.status(HttpStatus.CONFLICT)
                            .body(
                                    Problems.of(
                                            HttpStatus.CONFLICT,
                                            NOT_SETTLEABLE,
                                            "Only a Top-up whose refund failed or is held for an"
                                                    + " operator can be settled by hand; this one"
                                                    + " is "
                                                    + other.topUp().state()
                                                    + "."));
        };
    }
}
