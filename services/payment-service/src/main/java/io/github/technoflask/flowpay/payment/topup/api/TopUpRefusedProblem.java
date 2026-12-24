package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.payment.topup.usecase.StartTopUp;
import io.github.technoflask.flowpay.platform.Problems;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * A Refused Top-up as its owner's problem (S-19.6), like M2's declined Transfer (S-12.12): {@code
 * code} is wallet-service's decline code, passed through as it came, and {@code topUpId} names the
 * recorded Top-up. No card was charged.
 *
 * <p>Data only: the app writes the wording per code, so payment-service keeps no copy of
 * wallet-service's list of codes (row 0.29).
 *
 * <p>Status: 409 for {@link OpenFundingResult#WALLET_NOT_PROVISIONED}, as wallet-service answers
 * that fact everywhere (0.19, row 0.30): the request is fine, the caller's state isn't ready yet.
 * Every other refusal is about this request's amount, so 422.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TopUpRefusedProblem {

    static ResponseEntity.BodyBuilder status(StartTopUp.Refused refused) {
        return ResponseEntity.status(statusOf(refused));
    }

    static ProblemDetail of(StartTopUp.Refused refused) {
        ProblemDetail problem =
                Problems.of(
                        statusOf(refused),
                        refused.reason(),
                        "Your Wallet can't take this top-up; no card was charged.");
        problem.setProperty("topUpId", refused.topUp().id());
        return problem;
    }

    private static HttpStatus statusOf(StartTopUp.Refused refused) {
        return OpenFundingResult.WALLET_NOT_PROVISIONED.equals(refused.reason())
                ? HttpStatus.CONFLICT
                : HttpStatus.UNPROCESSABLE_CONTENT;
    }
}
