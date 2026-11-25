package io.github.technoflask.flowpay.wallet.wallet.api;

import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.platform.Problems;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** Problems about the caller's Wallet that every feature answers the same way (ADR-0012). */
public final class WalletProblems {

    private WalletProblems() {}

    /**
     * 409: the request is fine, but the caller's state does not allow it yet. A 404 would read as a
     * wrong URL; this code tells the app to wait for KYC to finish.
     */
    public static ResponseEntity<ProblemDetail> notProvisioned() {
        HttpStatus status = HttpStatus.CONFLICT;
        return ResponseEntity.status(status)
                .body(
                        Problems.of(
                                status,
                                OpenFundingResult.WALLET_NOT_PROVISIONED,
                                "You don't have a Wallet yet. It is set up once your identity is"
                                        + " verified."));
    }
}
