package io.github.technoflask.flowpay.wallet.transfer.api;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.idempotency.Idempotent;
import io.github.technoflask.flowpay.wallet.transfer.api.dto.TransferRequest;
import io.github.technoflask.flowpay.wallet.transfer.api.dto.TransferResponse;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.usecase.GetTransfer;
import io.github.technoflask.flowpay.wallet.transfer.usecase.SendTransfer;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Transfers between Customers (#36). A Transfer is its own resource, not under either Wallet: it
 * has two parties. Activity, a Wallet's whole history, lives under the Wallet (#38).
 *
 * <p>Endpoints only. The request and response are {@link TransferRequest} and {@link
 * TransferResponse}; a Declined Transfer's answer is {@link TransferDeclinedProblem}; the requests
 * that are not a Transfer are answered by {@link TransferExceptionHandler}. Notifications to both
 * Customers come separately, from the Transfer's event.
 */
@RestController
@RequestMapping("/v1/transfers")
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class TransferController {

    private final SendTransfer sendTransfer;
    private final GetTransfer getTransfer;

    /**
     * 201 with the Transfer and its {@code Location} when Completed; a 422 problem when Declined,
     * committed. Idempotent: a retry with the same {@code Idempotency-Key} replays the first answer
     * and moves the money once.
     */
    @Idempotent
    @PostMapping
    ResponseEntity<?> send(
            @CurrentCustomerId UUID customerId, @Valid @RequestBody TransferRequest request) {
        SendTransfer.Result result =
                sendTransfer.send(
                        customerId, request.handle(), request.money(), request.transferNote());
        return switch (result) {
            case SendTransfer.Completed completed -> completedAnswer(completed.transfer());
            case SendTransfer.Declined declined -> declinedAnswer(declined);
        };
    }

    /** 201, with the new Transfer's URL in {@code Location}. */
    private static ResponseEntity<TransferResponse> completedAnswer(Transfer transfer) {
        URI location = URI.create("/v1/transfers/" + transfer.id());
        TransferResponse body = TransferResponse.sent(transfer);
        return ResponseEntity.created(location).body(body);
    }

    /** 422, with what the sender may be told about why. */
    private static ResponseEntity<ProblemDetail> declinedAnswer(SendTransfer.Declined declined) {
        ProblemDetail problem = TransferDeclinedProblem.of(declined.transfer(), declined.decline());
        return ResponseEntity.unprocessableContent().body(problem);
    }

    /**
     * The Transfer, to its sender or to the recipient of a Completed one. Anyone else, the
     * recipient of a Declined one included, gets the 404 of a Transfer that does not exist.
     */
    @GetMapping("/{id}")
    ResponseEntity<?> get(@CurrentCustomerId UUID customerId, @PathVariable UUID id) {
        Optional<GetTransfer.View> view = getTransfer.get(customerId, id);
        if (view.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Problems.notFound());
        }
        TransferResponse body = TransferResponse.of(view.get());
        return ResponseEntity.ok(body);
    }
}
