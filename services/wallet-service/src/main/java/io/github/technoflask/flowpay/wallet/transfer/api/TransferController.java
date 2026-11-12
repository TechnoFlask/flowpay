package io.github.technoflask.flowpay.wallet.transfer.api;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.idempotency.Idempotent;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.transfer.usecase.GetTransfer;
import io.github.technoflask.flowpay.wallet.transfer.usecase.HandleNotFoundException;
import io.github.technoflask.flowpay.wallet.transfer.usecase.SelfTransferException;
import io.github.technoflask.flowpay.wallet.transfer.usecase.SendTransfer;
import io.github.technoflask.flowpay.wallet.transfer.usecase.WalletNotProvisionedException;
import io.github.technoflask.flowpay.wallet.wallet.api.AmountInput;
import io.github.technoflask.flowpay.wallet.wallet.api.MoneyResponse;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.net.URI;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Transfers between Customers (#36). A Transfer is its own resource, not under either Wallet: it
 * has two parties. Activity, a Wallet's whole history, lives under the Wallet (#38).
 *
 * <p>Every answer is data from the caller's side; the app writes the wording. Notifications to both
 * Customers come separately, from the Transfer's event.
 */
@RestController
@RequestMapping("/v1/transfers")
@RequiredArgsConstructor
class TransferController {

    /**
     * A Handle as typed: any case, surrounding spaces allowed, {@code @flowpay} required.
     * Lowercased and trimmed before lookup.
     */
    static final String HANDLE_INPUT = "(?i)^\\s*[a-z0-9.]{3,32}@flowpay\\s*$";

    private final SendTransfer sendTransfer;
    private final GetTransfer getTransfer;

    /**
     * @param recipientHandle the recipient's current Handle, e.g. {@code lucky.comet.04217@flowpay}
     * @param amount a decimal string, never a JSON number (ADR-0004)
     * @param currency ISO 4217; only {@code INR} for now
     * @param note optional, at most 100 characters, one line
     */
    record TransferRequest(
            @NotNull @Pattern(regexp = HANDLE_INPUT, message = "must be a FlowPay Handle")
                    String recipientHandle,
            @NotNull
                    @JsonDeserialize(using = AmountInput.JsonStringOnly.class)
                    @Pattern(regexp = AmountInput.PATTERN, message = AmountInput.MESSAGE)
                    String amount,
            @NotNull @Pattern(regexp = AmountInput.CURRENCY_PATTERN, message = "must be INR")
                    String currency,
            @ValidNote String note) {}

    /**
     * A Transfer from the caller's side.
     *
     * @param direction {@code SENT} or {@code RECEIVED}
     * @param counterpartyHandle the other party's current Handle
     * @param note the sender's note, or null
     * @param status {@code COMPLETED} or {@code DECLINED}; only its sender ever sees a Declined one
     * @param declineReason for a Declined Transfer, the reason as its sender may see it; else null
     * @param limitValue the sender's own broken Limit, for a Limit decline; else null
     */
    record TransferResponse(
            UUID id,
            String direction,
            String counterpartyHandle,
            MoneyResponse amount,
            String note,
            String status,
            String declineReason,
            MoneyResponse limitValue,
            Instant createdAt) {

        static TransferResponse of(GetTransfer.View view) {
            Transfer transfer = view.transfer();
            SenderDecline decline = view.decline().orElse(null);
            return new TransferResponse(
                    transfer.id(),
                    view.direction().name(),
                    view.counterpartyHandle(),
                    MoneyResponse.of(transfer.amount()),
                    transfer.note() == null ? null : transfer.note().value(),
                    transfer.status().name(),
                    decline == null ? null : decline.reason().name(),
                    decline == null || decline.limitValue() == null
                            ? null
                            : MoneyResponse.of(decline.limitValue()),
                    transfer.createdAt());
        }

        static TransferResponse sent(SendTransfer.Completed completed) {
            return of(
                    new GetTransfer.View(
                            completed.transfer(),
                            GetTransfer.Direction.SENT,
                            completed.recipientHandle().value(),
                            Optional.empty()));
        }
    }

    /**
     * 201 with the Transfer and its {@code Location} when Completed. A Declined Transfer is
     * committed and answered with a 422 problem whose {@code code} is the reason as the sender may
     * see it and whose {@code transferId} names the recorded Transfer.
     *
     * <p>Idempotent: a retry with the same {@code Idempotency-Key} replays the first answer,
     * Completed or Declined, and moves the money once.
     */
    @Idempotent
    @PostMapping
    ResponseEntity<?> send(
            @CurrentCustomerId UUID customerId, @Valid @RequestBody TransferRequest request) {
        Money amount = Money.parse(request.amount(), Currency.valueOf(request.currency()));
        return switch (sendTransfer.send(
                customerId,
                Handle.fromInput(request.recipientHandle()),
                amount,
                TransferNote.fromInput(request.note()))) {
            case SendTransfer.Completed completed ->
                    ResponseEntity.created(URI.create("/v1/transfers/" + completed.transfer().id()))
                            .body(TransferResponse.sent(completed));
            case SendTransfer.Declined declined -> {
                ProblemDetail problem =
                        Problems.of(
                                HttpStatus.UNPROCESSABLE_CONTENT,
                                declined.decline().reason().name(),
                                detail(declined.decline()));
                problem.setProperty("transferId", declined.transfer().id());
                yield ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(problem);
            }
        };
    }

    /**
     * The Transfer, to its sender or to the recipient of a Completed one. Anyone else, the
     * recipient of a Declined one included, gets the 404 of a Transfer that does not exist.
     */
    @GetMapping("/{id}")
    ResponseEntity<?> get(@CurrentCustomerId UUID customerId, @PathVariable UUID id) {
        return getTransfer
                .get(customerId, id)
                .<ResponseEntity<?>>map(view -> ResponseEntity.ok(TransferResponse.of(view)))
                .orElseGet(
                        () ->
                                ResponseEntity.status(HttpStatus.NOT_FOUND)
                                        .body(Problems.notFound()));
    }

    /**
     * Thrown, so it rolls back and nothing is kept under the key: a retry once the Wallet exists
     * sends.
     */
    @ExceptionHandler(WalletNotProvisionedException.class)
    ResponseEntity<ProblemDetail> noWallet() {
        return problem(
                HttpStatus.CONFLICT,
                "WALLET_NOT_PROVISIONED",
                "You don't have a Wallet yet. It is set up once your identity is verified.");
    }

    /** A Handle that never existed and a retired one answer the same. */
    @ExceptionHandler(HandleNotFoundException.class)
    ResponseEntity<ProblemDetail> noSuchHandle() {
        return problem(
                HttpStatus.NOT_FOUND, "WALLET_HANDLE_NOT_FOUND", "No Wallet has this Handle.");
    }

    @ExceptionHandler(SelfTransferException.class)
    ResponseEntity<ProblemDetail> toSelf() {
        return problem(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "WALLET_SELF_TRANSFER",
                "A Transfer goes to another Customer's Wallet, not your own.");
    }

    private static ResponseEntity<ProblemDetail> problem(
            HttpStatus status, String code, String detail) {
        return ResponseEntity.status(status).body(Problems.of(status, code, detail));
    }

    private static String detail(SenderDecline decline) {
        return switch (decline.reason()) {
            case WALLET_SENDER_NOT_OPEN -> "Your Wallet is not open, so it cannot send money.";
            case WALLET_INSUFFICIENT_MAIN_BALANCE -> "Your Main Balance is less than the amount.";
            case WALLET_TRANSFER_MAXIMUM_EXCEEDED ->
                    "A single Transfer may carry at most " + shown(decline) + ".";
            case WALLET_OUTFLOW_LIMIT_EXCEEDED ->
                    "This Transfer would take you over your Outflow Limit of "
                            + shown(decline)
                            + ".";
            case WALLET_RECIPIENT_CANNOT_RECEIVE -> "The recipient can't receive this Transfer.";
        };
    }

    private static String shown(SenderDecline decline) {
        return decline.limitValue().toPlainString() + " " + decline.limitValue().currency();
    }
}
