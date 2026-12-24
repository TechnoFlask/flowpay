package io.github.technoflask.flowpay.wallet.funding.usecase;

import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.FundingResource;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.funding.protocol.FindFunding;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * An operator cancels a stale Funding ({@link Funding#isStale}) once they have checked in Stripe
 * that its card was never charged. The last resort, for a Top-up whose workflow is beyond recovery:
 * payment-service's {@code recover} comes first, since a revived workflow settles both the Top-up
 * and this Funding, while a cancel here leaves the Top-up as it was. Until one of them happens the
 * Funding holds the Wallet's Funding Limit and Balance Cap headroom. The stale-Funding metric is
 * what sends them here.
 *
 * <p>The cancel itself is {@link CancelFunding}'s, under the Funding row's lock. Staleness is read
 * first, unlocked: it only grows, and if the Funding settles in between, the cancel finds it
 * settled and leaves it alone.
 *
 * <p>Only a stale one: a younger Pending Funding may still have a live workflow about to fund it.
 * Safe to repeat: a Funding already Cancelled answers as cancelled.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class CancelStaleFunding {

    private final Authorizer authorizer;
    private final FindFunding findFunding;
    private final CancelFunding cancelFunding;
    private final Clock clock;

    /** What the operator is told. */
    public sealed interface Result {}

    /** It is Cancelled now (or was already). */
    public record Cancelled(Funding funding) implements Result {}

    /** No such Funding. */
    public record NotFound() implements Result {}

    /** Settled already, or Pending but not yet stale. */
    public record NotStale(Funding funding) implements Result {}

    /**
     * @param fundingId the Funding's id, which is its top-up's id
     * @throws io.github.technoflask.flowpay.platform.authz.PolicyDeniedException if the caller
     *     isn't {@code ops}
     */
    public Result cancel(UUID fundingId) {
        authorizer.enforce(Action.CANCEL_STALE_FUNDING, new FundingResource(fundingId));
        Optional<Funding> found = findFunding.byId(fundingId);
        if (found.isEmpty()) {
            return new NotFound();
        }
        Funding funding = found.get();
        if (funding.status() == FundingStatus.CANCELLED) {
            return new Cancelled(funding);
        }
        if (!funding.isStale(Timestamps.now(clock))) {
            return new NotStale(funding);
        }
        Funding now = cancelFunding.cancel(fundingId);
        if (now.status() != FundingStatus.CANCELLED) {
            return new NotStale(now);
        }
        log.info("Stale Funding {} cancelled by an operator", fundingId);
        return new Cancelled(now);
    }
}
