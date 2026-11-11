package io.github.technoflask.flowpay.wallet.wallet.api;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.GetMyWallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.GetMyWallet.MyWallet;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's own Wallet (#11). {@code me}, not an id: the Wallet is found by the token's {@code
 * sub}, so there is no other Customer's Wallet to probe and no authz Action (ADR-0009, ADR-0010).
 */
@RestController
@RequestMapping("/v1/wallets")
@RequiredArgsConstructor
class WalletController {

    private final GetMyWallet myWallet;

    /**
     * @param status {@code OPEN}, {@code FROZEN} or {@code CLOSED}
     * @param limitTier the name of the Wallet's Limit Tier, e.g. {@code REGULAR}
     * @param mainBalance the spendable money; M3's Pots will be listed apart from it
     */
    record WalletResponse(
            UUID id,
            String handle,
            String status,
            String limitTier,
            MoneyResponse mainBalance,
            Instant provisionedAt) {

        static WalletResponse of(MyWallet mine) {
            Wallet wallet = mine.wallet();
            return new WalletResponse(
                    wallet.id(),
                    wallet.handle().value(),
                    wallet.status().name(),
                    wallet.limitTier().value(),
                    MoneyResponse.of(mine.mainBalance()),
                    wallet.provisionedAt());
        }
    }

    /** 404 until KYC is Verified and the Wallet has been provisioned; the client polls. */
    @GetMapping("/me")
    WalletResponse me(@CurrentCustomerId UUID customerId) {
        return myWallet.handle(customerId)
                .map(WalletResponse::of)
                .orElseThrow(
                        () ->
                                new ErrorResponseException(
                                        HttpStatus.NOT_FOUND, Problems.notFound(), null));
    }
}
