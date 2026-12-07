package io.github.technoflask.flowpay.wallet.funding.api;

import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * 409 for an operator's cancel of a Funding that isn't stale (ADR-0012): settled already, or
 * Pending but younger than {@link Funding#STALE_AFTER}, so its workflow may still fund it.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class FundingNotStaleProblem {

    static final String CODE = "WALLET_FUNDING_NOT_STALE";

    static ProblemDetail of(Funding funding) {
        String detail =
                "Only a Funding still Pending "
                        + Funding.STALE_AFTER.toMinutes()
                        + " minutes after opening can be cancelled; this one is "
                        + funding.status()
                        + ", opened at "
                        + funding.createdAt()
                        + ".";
        return Problems.of(HttpStatus.CONFLICT, CODE, detail);
    }
}
