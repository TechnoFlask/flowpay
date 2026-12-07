package io.github.technoflask.flowpay.wallet.funding.outbox;

import io.github.technoflask.flowpay.contracts.events.wallet.FundingCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.FundingDeclined;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.shared.outbox.WalletAggregate;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * A recorded Funding as the event other services read (ADR-0011): the mapping from the domain to
 * the published contract, kept out of the use cases.
 *
 * <p>Funding events go on the Wallet's topic, keyed by the Wallet, so a Wallet's events stay in
 * order with its {@code WalletProvisioned}.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class FundingEvents {

    public static OutboxEvent completed(Funding funding, Wallet wallet) {
        FundingCompleted payload =
                new FundingCompleted(
                        funding.id(),
                        wallet.id(),
                        wallet.customerId(),
                        funding.amount().toPlainString(),
                        funding.amount().currency().name());
        return new OutboxEvent(
                WalletAggregate.TYPE,
                wallet.id(),
                FundingCompleted.TYPE,
                FundingCompleted.VERSION,
                payload);
    }

    public static OutboxEvent declined(Funding funding, Wallet wallet) {
        FundingDeclined payload =
                new FundingDeclined(
                        funding.id(),
                        wallet.id(),
                        wallet.customerId(),
                        funding.amount().toPlainString(),
                        funding.amount().currency().name(),
                        funding.requireDeclineReason().code());
        return new OutboxEvent(
                WalletAggregate.TYPE,
                wallet.id(),
                FundingDeclined.TYPE,
                FundingDeclined.VERSION,
                payload);
    }
}
