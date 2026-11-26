package io.github.technoflask.flowpay.reporting.flow.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * The parts of Wallet's public payloads that a fact needs, and nothing more (ADR-0014): the other
 * fields, Customer IDs, Handles and a Transfer's note among them, are ignored when deserializing,
 * so they never reach the service past it.
 *
 * <p>The type names come from {@code libs/contracts}, the producer's records (ADR-0011). The
 * payloads stay local tolerant readers: they validate only what reporting needs, and a payload that
 * fails is a poison event, sent to the DLT.
 */
final class ConsumedPayloads {

    static final String FUNDING_COMPLETED =
            io.github.technoflask.flowpay.contracts.events.wallet.FundingCompleted.TYPE;
    static final String TRANSFER_COMPLETED =
            io.github.technoflask.flowpay.contracts.events.wallet.TransferCompleted.TYPE;

    /** Every payload this service reads is at version 1. */
    static final int V1 = 1;

    /**
     * A plain positive decimal with no exponent, at most 12 integer digits, as wallet-service
     * writes amounts (ADR-0004). Zero is refused: a completed money movement moved some money.
     */
    static final String AMOUNT = "^(?!0+(\\.0+)?$)(0|[1-9][0-9]{0,11})(\\.[0-9]{1,4})?$";

    static final String CURRENCY = "^[A-Z]{3}$";

    private ConsumedPayloads() {}

    /** A payload that moved money: all a fact takes from it. */
    interface MovedMoney {
        String amount();

        String currency();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record FundingCompleted(
            @NotNull @Pattern(regexp = AMOUNT) String amount,
            @NotNull @Pattern(regexp = CURRENCY) String currency)
            implements MovedMoney {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record TransferCompleted(
            @NotNull @Pattern(regexp = AMOUNT) String amount,
            @NotNull @Pattern(regexp = CURRENCY) String currency)
            implements MovedMoney {}
}
