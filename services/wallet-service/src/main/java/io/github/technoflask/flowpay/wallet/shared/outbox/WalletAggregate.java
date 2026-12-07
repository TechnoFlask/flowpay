package io.github.technoflask.flowpay.wallet.shared.outbox;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * The outbox aggregate type of the events about a Wallet itself: provisioning, Fundings and dispute
 * holds, all on {@code flowpay.wallet.wallet} and keyed by the Wallet's id, so one Wallet's events
 * stay in order. Transfers have their own aggregate and topic.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WalletAggregate {

    public static final String TYPE = "wallet";
}
