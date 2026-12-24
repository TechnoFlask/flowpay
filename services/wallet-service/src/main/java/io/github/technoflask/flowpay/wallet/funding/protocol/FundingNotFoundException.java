package io.github.technoflask.flowpay.wallet.funding.protocol;

import java.util.UUID;

/**
 * No Funding has this top-up id. The workflow only settles a Funding that Open Funding answered,
 * and a declined Open Funding stores its row too, so this is never a business case: a forged
 * caller, lost data or a misrouted call. Retrying would only fail again. Nothing is written.
 *
 * <p>In {@code protocol}: the dispute feature throws and catches it too.
 */
public class FundingNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public FundingNotFoundException(UUID topUpId) {
        super("No Funding for top-up " + topUpId);
    }
}
