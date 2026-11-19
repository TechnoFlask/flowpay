package io.github.technoflask.flowpay.wallet.activity.api;

import io.github.technoflask.flowpay.wallet.wallet.api.WalletProblems;
import io.github.technoflask.flowpay.wallet.wallet.usecase.exception.WalletNotProvisionedException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Activity's problems, for its controller only, ordered before the platform's advice, which answers
 * everything else (a bad {@code cursor} or {@code limit} included).
 */
@RestControllerAdvice(assignableTypes = ActivityController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class ActivityExceptionHandler {

    /** The caller's KYC is not Verified yet; it clears once their Wallet exists. */
    @ExceptionHandler(WalletNotProvisionedException.class)
    ResponseEntity<ProblemDetail> noWallet() {
        return WalletProblems.notProvisioned();
    }
}
