package io.github.technoflask.flowpay.wallet.contact.usecase.exception;

/** The caller has named as many Handles as they may. */
public class TooManyContactsException extends RuntimeException {

    public TooManyContactsException() {
        super("The caller has too many Contacts");
    }
}
