package io.github.technoflask.flowpay.wallet.transfer.usecase.exception;

/** The Handle is the caller's own. Not a Transfer: a Transfer goes to another Customer. */
public class SelfTransferException extends RuntimeException {

    public SelfTransferException() {
        super("A Transfer goes to another Customer's Wallet");
    }
}
