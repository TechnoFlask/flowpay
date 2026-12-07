package io.github.technoflask.flowpay.wallet.funding.usecase;

import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.funding.protocol.FundingNotFoundException;
import io.github.technoflask.flowpay.wallet.funding.protocol.SettleFunding;
import java.time.Clock;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Cancels a top-up's Pending Funding once Stripe has confirmed its PaymentIntent was cancelled: the
 * card was never charged, so no money moves and the Funding's reservation of Funding Limit and
 * Balance Cap headroom is released by the status change alone.
 *
 * <p>In one transaction: lock the Funding row by its top-up id; if it is Pending, mark it
 * Cancelled; either way return the row as it now stands. A Funding that already settled is left
 * alone: the caller reads its status and decides (a Completed one means money with no charge behind
 * it, which the workflow alerts on).
 *
 * <p>Only the Funding row is locked: cancelling posts nothing, and leaving Pending never grows a
 * sum a Limit reads. Taking the row first keeps the lock order every Funding use case shares (the
 * Funding row, then Ledger Accounts), so a FundWallet of the same top-up runs entirely before or
 * after this, never interleaved.
 *
 * <p>No event: nothing moved, and no other service reads an abandoned top-up from Wallet; the
 * Top-up in payment-service records the cancellation.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class CancelFunding {

    private final FundingRepository fundings;
    private final SettleFunding settleFunding;
    private final Clock clock;

    /**
     * @param topUpId the top-up id Open Funding admitted, which is the Funding's id
     * @return the Funding as it now stands: Cancelled, or the outcome it had already settled to
     * @throws FundingNotFoundException if no Funding has this id; nothing is written
     */
    @Transactional
    public Funding cancel(UUID topUpId) {
        Funding funding =
                fundings.lock(topUpId).orElseThrow(() -> new FundingNotFoundException(topUpId));
        if (!funding.isPending()) {
            log.info("Funding {} is already {}; not cancelling it", topUpId, funding.status());
            return funding;
        }
        Funding cancelled = funding.cancel(Timestamps.now(clock));
        settleFunding.settle(cancelled);
        log.info("Funding {} to Wallet {} cancelled", topUpId, cancelled.walletId());
        return cancelled;
    }
}
