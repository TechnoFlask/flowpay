package io.github.technoflask.flowpay.wallet.wallet.api;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.wallet.shared.api.WalletProblems;
import io.github.technoflask.flowpay.wallet.wallet.api.dto.MonthTotalsResponse;
import io.github.technoflask.flowpay.wallet.wallet.api.dto.WalletResponse;
import io.github.technoflask.flowpay.wallet.wallet.usecase.GetMyWallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ReadMonthTotals;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's own Wallet (#11). {@code me}, not an id: the Wallet is found by the token's {@code
 * sub}, so there is no other Customer's Wallet to probe and no authz Action (ADR-0009, ADR-0010).
 *
 * <p>Endpoints only; the responses are {@link WalletResponse} and {@link
 * MonthTotalsResponse.Months}.
 */
@RestController
@RequestMapping("/v1/wallets")
@RequiredArgsConstructor
class WalletController {

    private final GetMyWallet myWallet;
    private final ReadMonthTotals monthTotals;

    /**
     * 409 {@code WALLET_NOT_PROVISIONED} until KYC is Verified and the Wallet has been provisioned;
     * the client polls.
     */
    @GetMapping("/me")
    ResponseEntity<?> me(@CurrentCustomerId UUID customerId) {
        return myWallet.forCustomer(customerId)
                .<ResponseEntity<?>>map(mine -> ResponseEntity.ok(WalletResponse.of(mine)))
                .orElseGet(WalletProblems::notProvisioned);
    }

    /** What came in and went out each month: an app that pages through Activity can't add it up. */
    @GetMapping("/me/months")
    ResponseEntity<?> months(@CurrentCustomerId UUID customerId) {
        return monthTotals
                .forCustomer(customerId)
                .<ResponseEntity<?>>map(
                        months -> ResponseEntity.ok(MonthTotalsResponse.Months.of(months)))
                .orElseGet(WalletProblems::notProvisioned);
    }
}
