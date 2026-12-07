package io.github.technoflask.flowpay.wallet.dispute.outbox;

import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldForfeited;
import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldPlaced;
import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldReleased;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHold;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHoldStatus;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.shared.outbox.WalletAggregate;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * A dispute hold as the events other services read (ADR-0011): the mapping from the domain to the
 * published contracts, kept out of the use cases. Only a hold that moved money has events; the use
 * cases check {@link DisputeHold#holdsMoney()} first.
 *
 * <p>On the Wallet's topic, keyed by the Wallet, like Funding's, so a Wallet's events stay in
 * order.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class DisputeHoldEvents {

    public static OutboxEvent placed(DisputeHold hold, Funding funding, Wallet wallet) {
        DisputeHoldPlaced payload =
                new DisputeHoldPlaced(
                        funding.id(),
                        wallet.id(),
                        wallet.customerId(),
                        hold.heldAmount().toPlainString(),
                        hold.heldAmount().currency().name(),
                        funding.amount().toPlainString(),
                        funding.createdAt());
        return event(wallet, DisputeHoldPlaced.TYPE, DisputeHoldPlaced.VERSION, payload);
    }

    /** {@link DisputeHoldReleased} or {@link DisputeHoldForfeited}, by the hold's outcome. */
    public static OutboxEvent resolved(DisputeHold hold, Funding funding, Wallet wallet) {
        String held = hold.heldAmount().toPlainString();
        String currency = hold.heldAmount().currency().name();
        String funded = funding.amount().toPlainString();
        return switch (hold.status()) {
            case RELEASED ->
                    event(
                            wallet,
                            DisputeHoldReleased.TYPE,
                            DisputeHoldReleased.VERSION,
                            new DisputeHoldReleased(
                                    funding.id(),
                                    wallet.id(),
                                    wallet.customerId(),
                                    held,
                                    currency,
                                    funded,
                                    funding.createdAt()));
            case FORFEITED ->
                    event(
                            wallet,
                            DisputeHoldForfeited.TYPE,
                            DisputeHoldForfeited.VERSION,
                            new DisputeHoldForfeited(
                                    funding.id(),
                                    wallet.id(),
                                    wallet.customerId(),
                                    held,
                                    currency,
                                    funded,
                                    funding.createdAt()));
            case HELD ->
                    throw new IllegalArgumentException(
                            "Dispute hold " + hold.disputeId() + " is " + DisputeHoldStatus.HELD);
        };
    }

    private static OutboxEvent event(Wallet wallet, String type, int version, Object payload) {
        return new OutboxEvent(WalletAggregate.TYPE, wallet.id(), type, version, payload);
    }
}
