package io.github.technoflask.flowpay.reporting.shared;

/**
 * The formats every consumed payload's amounts and currencies are checked against, shared by each
 * module's tolerant readers. A payload that fails one is a poison event, sent to the DLT.
 *
 * <p>They match what reporting's tables accept, which follow wallet-service's checks (ADR-0004):
 * INR only for now, at most two decimals. An event in another currency is dead-lettered until
 * reporting adds that currency here and in its checks.
 */
public final class ConsumedFormats {

    /**
     * A plain positive decimal with no exponent, at most 12 integer digits and two decimals, as the
     * producers write INR amounts (ADR-0004). Zero is refused: what reporting counts or sums always
     * has some money.
     */
    public static final String AMOUNT = "^(?!0+(\\.0+)?$)(0|[1-9][0-9]{0,11})(\\.[0-9]{1,2})?$";

    /** The currencies reporting records: INR only for now. */
    public static final String CURRENCY = "^INR$";

    private ConsumedFormats() {}
}
