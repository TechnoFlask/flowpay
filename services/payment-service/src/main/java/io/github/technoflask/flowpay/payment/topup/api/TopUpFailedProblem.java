package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.topup.api.dto.TopUpResponse;
import io.github.technoflask.flowpay.payment.topup.usecase.StartTopUp;
import io.github.technoflask.flowpay.platform.Problems;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * A Failed Top-up as its owner's problem (S-20.6): 500, because the cause is always ours (Stripe
 * refused our request or our key). One code for every cause: the Customer's next step is the same
 * for each, and the cause would only leak internals. The same answer on every repeat with the same
 * key, since the row is final; a new attempt needs a new key.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TopUpFailedProblem {

    static final String CODE = TopUpResponse.FAILURE_CODE;

    static final String DETAIL =
            "We couldn't start this payment; no card was charged. Try again later with a new"
                    + " Idempotency-Key, and quote the topUpId if it keeps happening.";

    static ProblemDetail of(StartTopUp.Failed failed) {
        ProblemDetail problem = Problems.of(HttpStatus.INTERNAL_SERVER_ERROR, CODE, DETAIL);
        problem.setProperty("topUpId", failed.topUp().id());
        return problem;
    }
}
