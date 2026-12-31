package io.github.technoflask.flowpay.wallet.transfer.api.dto;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.api.AmountInput;
import io.github.technoflask.flowpay.wallet.shared.api.ValidLine;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * A request to send a Transfer. Everything is validated before the endpoint runs, so a bad request
 * never claims its idempotency key; the conversions below cannot fail after that.
 *
 * @param recipientHandle the recipient's current Handle, e.g. {@code lucky.comet.04217@flowpay}, in
 *     any case and with surrounding spaces allowed
 * @param amount a decimal string, never a JSON number (ADR-0004)
 * @param currency ISO 4217; only {@code INR} for now
 * @param note optional, at most 100 characters, one line
 */
public record TransferRequest(
        @NotNull @Pattern(regexp = HANDLE_INPUT, message = "must be a FlowPay Handle")
                String recipientHandle,
        @NotNull
                @JsonDeserialize(using = AmountInput.JsonStringOnly.class)
                @Pattern(regexp = AmountInput.PATTERN, message = AmountInput.MESSAGE)
                String amount,
        @NotNull @Pattern(regexp = AmountInput.CURRENCY_PATTERN, message = "must be INR")
                String currency,
        @ValidLine(max = TransferNote.MAX_CHARACTERS) @Nullable String note) {

    /**
     * A Handle as typed: any case, surrounding spaces allowed, {@code @flowpay} required.
     * ASCII-only case folding ({@code (?i)} without {@code UNICODE_CASE}), so look-alike letters
     * don't match.
     */
    static final String HANDLE_INPUT = "(?i)^\\s*[a-z0-9.]{3,32}@flowpay\\s*$";

    public Handle handle() {
        return Handle.fromInput(recipientHandle);
    }

    public Money money() {
        return Money.parse(amount, Currency.valueOf(currency));
    }

    /** The note, trimmed; null for none or a blank one. */
    public @Nullable TransferNote transferNote() {
        return TransferNote.fromInput(note).orElse(null);
    }
}
