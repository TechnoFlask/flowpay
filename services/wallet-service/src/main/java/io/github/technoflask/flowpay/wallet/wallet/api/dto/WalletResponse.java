package io.github.technoflask.flowpay.wallet.wallet.api.dto;

import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.GetMyWallet.MyWallet;
import java.time.Instant;
import java.util.UUID;

/**
 * The caller's Wallet as {@code GET /v1/wallets/me} returns it.
 *
 * @param status {@code OPEN}, {@code FROZEN} or {@code CLOSED}
 * @param limitTier the name of the Wallet's Limit Tier, e.g. {@code REGULAR}
 * @param mainBalance the spendable money; M3's Pots will be listed apart from it
 * @param limits the Wallet's Limits and how much of each is used
 */
public record WalletResponse(
        UUID id,
        String handle,
        String status,
        String limitTier,
        MoneyResponse mainBalance,
        LimitsResponse limits,
        Instant provisionedAt) {

    public static WalletResponse of(MyWallet mine) {
        Wallet wallet = mine.wallet();
        return new WalletResponse(
                wallet.id(),
                wallet.handle().value(),
                wallet.status().name(),
                wallet.limitTier().value(),
                MoneyResponse.of(mine.mainBalance()),
                LimitsResponse.of(mine.limits()),
                wallet.provisionedAt());
    }
}
