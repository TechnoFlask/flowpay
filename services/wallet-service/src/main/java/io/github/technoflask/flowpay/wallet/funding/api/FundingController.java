package io.github.technoflask.flowpay.wallet.funding.api;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.wallet.funding.api.dto.FundingResponse;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.usecase.GetFunding;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Fundings, read-only: a Funding is opened and settled by the top-up workflow's activities, never
 * over HTTP. Its own resource, found by its id, which is the top-up id, so the app can open it from
 * Activity or from the Top-up.
 */
@RestController
@RequestMapping("/v1/fundings")
@RequiredArgsConstructor
class FundingController {

    private final GetFunding getFunding;

    /**
     * The Funding, to its Wallet's owner; anyone else gets the 404 of a Funding that does not
     * exist.
     */
    @GetMapping("/{id}")
    ResponseEntity<?> get(@CurrentCustomerId UUID customerId, @PathVariable UUID id) {
        Optional<Funding> funding = getFunding.get(customerId, id);
        if (funding.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Problems.notFound());
        }
        return ResponseEntity.ok(FundingResponse.of(funding.get()));
    }
}
