package io.github.technoflask.flowpay.wallet.transfer.usecase.exception;

/**
 * No Wallet has this Handle as its current one: it never existed, or it was retired. Both answer
 * the same. Not a Transfer, so nothing is kept, and a retry once the Handle exists sends.
 */
public class HandleNotFoundException extends RuntimeException {

    public HandleNotFoundException() {
        super("No Wallet has this Handle");
    }
}
