package io.github.technoflask.flowpay.payment.dispute.api;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeSaga.HeldStepDecision;
import io.github.technoflask.flowpay.payment.dispute.usecase.DecideDisputeMoneyStep;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.authz.Ops;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The {@code ops} endpoints for a money step a dispute's workflow holds: retry it once the data is
 * fixed, or skip it once it was settled by hand. Not {@code @Idempotent}: each step is idempotent
 * on the dispute id, and a repeat finds nothing held, so it answers 409.
 *
 * <p>Each answers 204 once the workflow has taken the decision; 404 for no such dispute; 409
 * {@value #NOT_WAITING} if nothing is held; 403 {@code PAYMENT_OPS_ONLY} without the role; 503 if
 * the workflow can't be reached.
 */
@RestController
@RequiredArgsConstructor
class DisputeOpsController {

    /** Only a held money step can be decided. */
    static final String NOT_WAITING = "PAYMENT_DISPUTE_NOT_WAITING";

    private final DecideDisputeMoneyStep decide;

    @PostMapping(Ops.PATH_PREFIX + "/disputes/{id}/money-step-retry")
    ResponseEntity<?> retry(@PathVariable String id) {
        return answer(decide.decide(id, HeldStepDecision.RETRY));
    }

    @PostMapping(Ops.PATH_PREFIX + "/disputes/{id}/money-step-skip")
    ResponseEntity<?> skip(@PathVariable String id) {
        return answer(decide.decide(id, HeldStepDecision.SKIP));
    }

    private static ResponseEntity<?> answer(DecideDisputeMoneyStep.Result result) {
        return switch (result) {
            case TAKEN -> ResponseEntity.noContent().build();
            case NOT_FOUND -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(Problems.notFound());
            case NOT_WAITING ->
                    ResponseEntity.status(HttpStatus.CONFLICT)
                            .body(
                                    Problems.of(
                                            HttpStatus.CONFLICT,
                                            NOT_WAITING,
                                            "Only a money step held for an operator can be"
                                                    + " decided; this dispute holds none."));
        };
    }
}
