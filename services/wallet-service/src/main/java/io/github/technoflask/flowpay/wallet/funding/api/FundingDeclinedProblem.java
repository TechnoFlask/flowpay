package io.github.technoflask.flowpay.wallet.funding.api;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.wallet.api.dto.MoneyResponse;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * A Declined Funding as a 422 problem (ADR-0012): {@code code} is the reason, which its owner may
 * see in full (a Funding has no counterparty), and {@code fundingId} names the recorded Funding. A
 * Limit decline also carries {@code limitValue}, the Limit's amount, for the app to show.
 */
final class FundingDeclinedProblem {

    private FundingDeclinedProblem() {}

    static ProblemDetail of(Funding funding) {
        ProblemDetail problem =
                Problems.of(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        funding.requireDeclineReason().name(),
                        detail(funding));
        problem.setProperty("fundingId", funding.id());
        Money limitValue = funding.limitValue();
        if (limitValue != null) {
            problem.setProperty("limitValue", MoneyResponse.of(limitValue));
        }
        return problem;
    }

    private static String detail(Funding funding) {
        return switch (funding.requireDeclineReason()) {
            case WALLET_NOT_OPEN -> "Your Wallet is not open, so money cannot be added to it.";
            // Interim until #50 step 4 deletes this endpoint: only Open Funding declines these.
            case WALLET_FUNDING_MAXIMUM_EXCEEDED, WALLET_FUNDING_LIMIT_EXCEEDED ->
                    throw new IllegalStateException(
                            "The dev Funding trigger checks no Funding Limit");
            case WALLET_BALANCE_CAP_EXCEEDED -> {
                // The constructor guarantees a Balance Cap decline carries the cap.
                Money cap = Objects.requireNonNull(funding.limitValue(), "limitValue");
                yield "Your Wallet would hold more than its Balance Cap of "
                        + cap.toPlainString()
                        + " "
                        + cap.currency()
                        + ".";
            }
        };
    }
}
