package io.github.technoflask.flowpay.wallet.funding.api;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.idempotency.Idempotent;
import io.github.technoflask.flowpay.wallet.funding.api.dto.FundingRequest;
import io.github.technoflask.flowpay.wallet.funding.api.dto.FundingResponse;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundWallet;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Funds the caller's own Wallet from nowhere, for development (#35): M2 has no payment gateway, and
 * every Wallet starts empty. It is a trigger only; {@link FundWallet} does the work, and M3's
 * payment-service confirmation will call the same use case.
 *
 * <p>The bean exists only under the {@code dev} profile, so everywhere else the path is a plain
 * 404, the same as any path that does not exist. Under {@code /v1/dev}, so a gateway can also
 * refuse the whole prefix outside development.
 *
 * <p>Idempotent: a retry with the same {@code Idempotency-Key} replays the first answer, Completed
 * or Declined, without funding twice. Its exceptions are answered by {@link
 * FundingExceptionHandler}.
 */
@Profile("dev")
@RestController
@RequestMapping("/v1/dev/wallets/me/fundings")
@RequiredArgsConstructor
class DevFundingController {

    private final FundWallet fundWallet;

    /**
     * 201 with the Funding when Completed. A Declined Funding is committed and answered with a 422
     * problem ({@link FundingDeclinedProblem}). No {@code Location}: a Funding has no resource of
     * its own; it appears in Activity (#38).
     */
    @Idempotent
    @PostMapping
    ResponseEntity<?> fund(
            @CurrentCustomerId UUID customerId, @Valid @RequestBody FundingRequest request) {
        return switch (fundWallet.fund(customerId, request.money())) {
            case FundWallet.Completed completed ->
                    ResponseEntity.status(HttpStatus.CREATED)
                            .body(FundingResponse.of(completed.funding()));
            case FundWallet.Declined declined ->
                    ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                            .body(FundingDeclinedProblem.of(declined.funding()));
        };
    }
}
