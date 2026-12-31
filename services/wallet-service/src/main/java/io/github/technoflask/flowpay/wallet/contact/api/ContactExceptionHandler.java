package io.github.technoflask.flowpay.wallet.contact.api;

import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.wallet.contact.usecase.exception.TooManyContactsException;
import io.github.technoflask.flowpay.wallet.shared.api.WalletProblems;
import io.github.technoflask.flowpay.wallet.wallet.protocol.WalletNotProvisionedException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** What the Contact controller refuses, as problems. Ordered before the platform's advice. */
@RestControllerAdvice(assignableTypes = ContactController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class ContactExceptionHandler {

    /** The caller's KYC is not Verified yet; it clears once their Wallet exists. */
    @ExceptionHandler(WalletNotProvisionedException.class)
    ResponseEntity<ProblemDetail> noWallet() {
        return WalletProblems.notProvisioned();
    }

    @ExceptionHandler(TooManyContactsException.class)
    ResponseEntity<ProblemDetail> tooMany() {
        HttpStatus status = HttpStatus.UNPROCESSABLE_CONTENT;
        return ResponseEntity.status(status)
                .body(
                        Problems.of(
                                status,
                                "WALLET_TOO_MANY_CONTACTS",
                                "You have named as many Handles as you can. Remove a name first."));
    }
}
