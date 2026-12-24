package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.topup.api.dto.TopUpRequest;
import io.github.technoflask.flowpay.payment.topup.api.dto.TopUpResponse;
import io.github.technoflask.flowpay.payment.topup.usecase.GetTopUp;
import io.github.technoflask.flowpay.payment.topup.usecase.StartTopUp;
import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.idempotency.IdempotencyProblems;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Card top-ups (S-19). Not {@code @Idempotent}: the Top-up row is the idempotency record (S-19.2),
 * so the request isn't held in a transaction while it waits on the workflow. Clients still send an
 * {@code Idempotency-Key} and get the same codes as on every other money endpoint.
 */
@RestController
@RequestMapping("/v1/top-ups")
@RequiredArgsConstructor
class TopUpController {

    private final StartTopUp startTopUp;
    private final GetTopUp getTopUp;

    /**
     * 201 with the Top-up and its {@code client_secret}; 422 when refused, 409 when refused for
     * having no Wallet (committed, the same on every repeat); 500 {@code PAYMENT_TOP_UP_FAILED}
     * when we couldn't create the payment (also the same on every repeat); 202 with the Top-up when
     * the workflow hasn't answered in time, to be polled at its {@code Location}; 503 when the
     * workflow engine can't be reached. A repeat with the same key gets the same Top-up and no
     * second payment.
     */
    @PostMapping
    ResponseEntity<?> start(
            @CurrentCustomerId UUID customerId,
            @RequestHeader(name = "Idempotency-Key", required = false) @Nullable String key,
            @Valid @RequestBody TopUpRequest request) {
        String validKey = IdempotencyProblems.requireValidKey(key);
        StartTopUp.Result result = startTopUp.start(customerId, validKey, request.money());
        URI location = URI.create("/v1/top-ups/" + result.topUp().id());
        return switch (result) {
            case StartTopUp.Accepted accepted ->
                    ResponseEntity.created(location)
                            .body(TopUpResponse.of(accepted.topUp(), accepted.clientSecret()));
            case StartTopUp.Refused refused ->
                    TopUpRefusedProblem.status(refused)
                            .location(location)
                            .body(TopUpRefusedProblem.of(refused));
            case StartTopUp.Failed failed ->
                    ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .location(location)
                            .body(TopUpFailedProblem.of(failed));
            case StartTopUp.InProgress inProgress ->
                    ResponseEntity.accepted()
                            .location(location)
                            .body(TopUpResponse.of(inProgress.topUp(), null));
        };
    }

    /** The Top-up, to its owner; anyone else gets the 404 of a Top-up that does not exist. */
    @GetMapping("/{id}")
    ResponseEntity<?> get(@CurrentCustomerId UUID customerId, @PathVariable UUID id) {
        Optional<GetTopUp.View> view = getTopUp.get(customerId, id);
        if (view.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Problems.notFound());
        }
        return ResponseEntity.ok(TopUpResponse.of(view.get().topUp(), view.get().clientSecret()));
    }
}
