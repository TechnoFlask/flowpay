package io.github.technoflask.flowpay.wallet.wallet.api.dto;

import io.github.technoflask.flowpay.wallet.shared.api.MoneyResponse;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.GetMyWallet.MyWallet;
import java.time.Instant;
import java.util.UUID;

/**
 * The caller's Wallet as {@code GET /v1/wallets/me} returns it.
 *
 * @param status {@code OPEN}, {@code FROZEN} or {@code CLOSED}
 * @param limitTier the name of the Wallet's Limit Tier, e.g. {@code REGULAR}
 * @param mainBalance the spendable money
 * @param disputedBalance money disputes hold back until they are decided: the Customer's, but not
 *     spendable; always present, zero when nothing is held
 * @param limits the Wallet's Limits and how much of each is used
 */
public record WalletResponse(
        UUID id,
        String handle,
        String status,
        String limitTier,
        MoneyResponse mainBalance,
        MoneyResponse disputedBalance,
        LimitsResponse limits,
        Instant provisionedAt) {

    public static WalletResponse of(MyWallet mine) {
        Wallet wallet = mine.wallet();
        return new WalletResponse(
                wallet.id(),
                wallet.handle().value(),
                status(wallet.status()),
                wallet.limitTier().value(),
                MoneyResponse.of(mine.mainBalance()),
                MoneyResponse.of(mine.disputedBalance()),
                LimitsResponse.of(mine.limits()),
                wallet.provisionedAt());
    }

    /** Spelled out, so renaming a Java constant never changes the API. */
    private static String status(WalletStatus status) {
        return switch (status) {
            case OPEN -> "OPEN";
            case FROZEN -> "FROZEN";
            case CLOSED -> "CLOSED";
        };
    }
}
