package io.github.technoflask.flowpay.wallet.funding.api;

import io.github.technoflask.flowpay.wallet.wallet.api.WalletProblems;
import io.github.technoflask.flowpay.wallet.wallet.usecase.exception.WalletNotProvisionedException;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Funding's own exceptions as problems, for its controller only. Ordered before the platform's
 * advice, which answers everything else.
 */
@Profile("dev")
@RestControllerAdvice(assignableTypes = DevFundingController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class FundingExceptionHandler {

    /** Thrown, so it rolls back and is not stored: a retry once the Wallet exists funds it. */
    @ExceptionHandler(WalletNotProvisionedException.class)
    ResponseEntity<ProblemDetail> noWallet() {
        return WalletProblems.notProvisioned();
    }
}
