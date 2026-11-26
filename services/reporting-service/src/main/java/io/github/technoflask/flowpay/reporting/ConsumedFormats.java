package io.github.technoflask.flowpay.reporting;

/**
 * The formats every consumed payload's amounts and currencies are checked against, shared by each
 * module's tolerant readers. A payload that fails one is a poison event, sent to the DLT.
 */
public final class ConsumedFormats {

    /**
     * A plain positive decimal with no exponent, at most 12 integer digits, as the producers write
     * amounts (ADR-0004). Zero is refused: what reporting counts or sums always has some money.
     */
    public static final String AMOUNT = "^(?!0+(\\.0+)?$)(0|[1-9][0-9]{0,11})(\\.[0-9]{1,4})?$";

    /** ISO 4217, e.g. {@code INR}. */
    public static final String CURRENCY = "^[A-Z]{3}$";

    /** Every payload this service reads is at version 1. */
    public static final int V1 = 1;

    private ConsumedFormats() {}
}
