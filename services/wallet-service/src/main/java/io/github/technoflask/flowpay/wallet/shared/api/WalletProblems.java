package io.github.technoflask.flowpay.wallet.shared.api;

import io.github.technoflask.flowpay.platform.Problems;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** Problems about the caller's Wallet that every feature answers the same way (ADR-0012). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WalletProblems {

    /** The caller has no Wallet yet. */
    public static final String WALLET_NOT_PROVISIONED = "WALLET_NOT_PROVISIONED";

    /**
     * 409: the request is fine, but the caller's state does not allow it yet. A 404 would read as a
     * wrong URL; this code tells the app to wait for KYC to finish. {@code GET /v1/wallets/me}, the
     * call the app polls while KYC finishes, answers it too.
     */
    public static ResponseEntity<ProblemDetail> notProvisioned() {
        HttpStatus status = HttpStatus.CONFLICT;
        return ResponseEntity.status(status)
                .body(
                        Problems.of(
                                status,
                                WALLET_NOT_PROVISIONED,
                                "You don't have a Wallet yet. It is set up once your identity is"
                                        + " verified."));
    }
}
