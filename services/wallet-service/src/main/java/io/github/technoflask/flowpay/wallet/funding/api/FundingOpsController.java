package io.github.technoflask.flowpay.wallet.funding.api;

import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.authz.Ops;
import io.github.technoflask.flowpay.wallet.funding.api.dto.FundingResponse;
import io.github.technoflask.flowpay.wallet.funding.usecase.CancelStaleFunding;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The {@code ops} endpoint for a stale Funding: its Top-up's workflow is gone, payment-service's
 * {@code recover} had nothing to bring back, and the operator has checked in Stripe that the card
 * was never charged. Not {@code @Idempotent}: it moves no money, and a repeat answers the same 200.
 */
@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class FundingOpsController {

    private final CancelStaleFunding cancelStaleFunding;

    /**
     * 200 with the Funding, now CANCELLED (also on a repeat); 404 for no such Funding; 409 {@value
     * FundingNotStaleProblem#CODE} for a settled one or one not yet stale; 403 {@code
     * WALLET_OPS_ONLY} without the role.
     */
    @PostMapping(Ops.PATH_PREFIX + "/fundings/{id}/cancel")
    ResponseEntity<?> cancel(@PathVariable UUID id) {
        CancelStaleFunding.Result result = cancelStaleFunding.cancel(id);
        return switch (result) {
            case CancelStaleFunding.Cancelled cancelled ->
                    ResponseEntity.ok(FundingResponse.of(cancelled.funding()));
            case CancelStaleFunding.NotFound _ ->
                    ResponseEntity.status(HttpStatus.NOT_FOUND).body(Problems.notFound());
            case CancelStaleFunding.NotStale notStale ->
                    ResponseEntity.status(HttpStatus.CONFLICT)
                            .body(FundingNotStaleProblem.of(notStale.funding()));
        };
    }
}
