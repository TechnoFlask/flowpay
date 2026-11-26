package io.github.technoflask.flowpay.reporting.stock.api;

import static io.github.technoflask.flowpay.reporting.ConsumedFormats.AMOUNT;
import static io.github.technoflask.flowpay.reporting.ConsumedFormats.CURRENCY;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStock;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/**
 * The parts of Wallet's and payment's public payloads that the counts need, and nothing more
 * (ADR-0014). A Wallet is counted by its event alone, so {@code WalletProvisioned}'s Wallet ID,
 * Customer ID and Handle are all ignored when deserializing.
 *
 * <p>The type names come from {@code libs/contracts}, the producers' records (ADR-0011). The
 * payloads stay local tolerant readers, and one that fails validation is a poison event, sent to
 * the DLT.
 */
final class ConsumedPayloads {

    static final String WALLET_PROVISIONED =
            io.github.technoflask.flowpay.contracts.events.wallet.WalletProvisioned.TYPE;
    static final String DISPUTE_OPENED =
            io.github.technoflask.flowpay.contracts.events.payment.DisputeOpened.TYPE;
    static final String DISPUTE_WON =
            io.github.technoflask.flowpay.contracts.events.payment.DisputeWon.TYPE;
    static final String DISPUTE_LOST =
            io.github.technoflask.flowpay.contracts.events.payment.DisputeLost.TYPE;

    private ConsumedPayloads() {}

    /** Nothing read: that the event exists is the whole fact. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record WalletProvisioned() {}

    /**
     * {@code DisputeOpened}, {@code DisputeWon} and {@code DisputeLost} share one payload; the
     * event's type says which status it reports.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record DisputeChanged(
            @NotNull @Size(min = 1, max = 255) String disputeId,
            @NotNull @Pattern(regexp = AMOUNT) String amount,
            @NotNull @Pattern(regexp = CURRENCY) String currency) {

        DisputeStock at(DisputeStatus status) {
            return new DisputeStock(disputeId, status, new BigDecimal(amount), currency);
        }
    }
}
