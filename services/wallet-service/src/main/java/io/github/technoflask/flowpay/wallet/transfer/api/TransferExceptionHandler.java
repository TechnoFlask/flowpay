package io.github.technoflask.flowpay.wallet.transfer.api;

import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.wallet.transfer.usecase.HandleNotFoundException;
import io.github.technoflask.flowpay.wallet.transfer.usecase.SelfTransferException;
import io.github.technoflask.flowpay.wallet.transfer.usecase.WalletNotProvisionedException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * The requests that are not a Transfer, as problems, for the Transfer controller only. Each is
 * thrown, so it rolls back and nothing is kept under the idempotency key: a retry runs afresh. The
 * app tells them apart by {@code code}. Ordered before the platform's advice, which answers
 * everything else.
 */
@RestControllerAdvice(assignableTypes = TransferController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class TransferExceptionHandler {

    /** The caller's KYC is not Verified yet; it clears once their Wallet exists. */
    @ExceptionHandler(WalletNotProvisionedException.class)
    ResponseEntity<ProblemDetail> noWallet() {
        return problem(
                HttpStatus.CONFLICT,
                "WALLET_NOT_PROVISIONED",
                "You don't have a Wallet yet. It is set up once your identity is verified.");
    }

    /** A Handle that never existed and a retired one answer the same. */
    @ExceptionHandler(HandleNotFoundException.class)
    ResponseEntity<ProblemDetail> noSuchHandle() {
        return problem(
                HttpStatus.NOT_FOUND, "WALLET_HANDLE_NOT_FOUND", "No Wallet has this Handle.");
    }

    @ExceptionHandler(SelfTransferException.class)
    ResponseEntity<ProblemDetail> toSelf() {
        return problem(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "WALLET_SELF_TRANSFER",
                "A Transfer goes to another Customer's Wallet, not your own.");
    }

    private static ResponseEntity<ProblemDetail> problem(
            HttpStatus status, String code, String detail) {
        return ResponseEntity.status(status).body(Problems.of(status, code, detail));
    }
}
