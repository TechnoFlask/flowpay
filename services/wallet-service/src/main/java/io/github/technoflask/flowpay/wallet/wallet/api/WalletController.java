package io.github.technoflask.flowpay.wallet.wallet.api;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.wallet.wallet.api.dto.WalletResponse;
import io.github.technoflask.flowpay.wallet.wallet.usecase.GetMyWallet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's own Wallet (#11). {@code me}, not an id: the Wallet is found by the token's {@code
 * sub}, so there is no other Customer's Wallet to probe and no authz Action (ADR-0009, ADR-0010).
 *
 * <p>Endpoints only; the response is {@link WalletResponse}.
 */
@RestController
@RequestMapping("/v1/wallets")
@RequiredArgsConstructor
class WalletController {

    private final GetMyWallet myWallet;

    /** 404 until KYC is Verified and the Wallet has been provisioned; the client polls. */
    @GetMapping("/me")
    ResponseEntity<?> me(@CurrentCustomerId UUID customerId) {
        return myWallet.forCustomer(customerId)
                .<ResponseEntity<?>>map(mine -> ResponseEntity.ok(WalletResponse.of(mine)))
                .orElseGet(
                        () ->
                                ResponseEntity.status(HttpStatus.NOT_FOUND)
                                        .body(Problems.notFound()));
    }
}
