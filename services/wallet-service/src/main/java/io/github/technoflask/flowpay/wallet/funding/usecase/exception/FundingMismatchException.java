package io.github.technoflask.flowpay.wallet.funding.usecase.exception;

import java.util.UUID;

/**
 * A top-up id already keys a Funding for another Wallet or amount. A retry repeats its input
 * exactly, so this is never a retry: it is a caller bug or a forged request, and retrying it would
 * only fail again. Nothing is written.
 */
public class FundingMismatchException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public FundingMismatchException(UUID topUpId) {
        super("Top-up " + topUpId + " already keys a Funding for another Wallet or amount");
    }
}
