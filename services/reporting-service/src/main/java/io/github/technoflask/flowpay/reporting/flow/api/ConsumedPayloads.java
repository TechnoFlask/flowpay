package io.github.technoflask.flowpay.reporting.flow.api;

import static io.github.technoflask.flowpay.reporting.ConsumedFormats.AMOUNT;
import static io.github.technoflask.flowpay.reporting.ConsumedFormats.CURRENCY;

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
