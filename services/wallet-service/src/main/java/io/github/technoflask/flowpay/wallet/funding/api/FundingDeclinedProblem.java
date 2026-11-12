package io.github.technoflask.flowpay.wallet.funding.api;

import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * A Declined Funding as a 422 problem (ADR-0012): {@code code} is the reason, which its owner may
 * see in full (a Funding has no counterparty), and {@code fundingId} names the recorded Funding.
 */
final class FundingDeclinedProblem {

    private FundingDeclinedProblem() {}

    static ProblemDetail of(Funding funding) {
        ProblemDetail problem =
                Problems.of(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        funding.declineReason().name(),
                        detail(funding));
        problem.setProperty("fundingId", funding.id());
        return problem;
    }

    private static String detail(Funding funding) {
        return switch (funding.declineReason()) {
            case WALLET_NOT_OPEN -> "Your Wallet is not open, so money cannot be added to it.";
            case WALLET_BALANCE_CAP_EXCEEDED ->
                    "Your Wallet would hold more than its Balance Cap of "
                            + funding.limitValue().toPlainString()
                            + " "
                            + funding.limitValue().currency()
                            + ".";
        };
    }
}
