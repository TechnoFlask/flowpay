package io.github.technoflask.flowpay.platform.authz;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * Every action FlowPay authorizes, each on one type of resource and with its policy: the one place
 * to audit who may do what (ADR-0010). An action without a policy does not compile, so deny by
 * default is enforced by the compiler. Features add their actions here as they are built.
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum Action {
    /** Read one Transfer by its id: its sender, or the recipient of a Completed one. */
    VIEW_TRANSFER(TransferResource.class, TransferPolicies::view),

    /** Record that a failed refund was paid back outside Stripe: {@code ops} only. */
    SETTLE_TOP_UP_MANUALLY(TopUpResource.class, TopUpPolicies::settleManually),

    /** Retry a refund held for an operator: {@code ops} only. */
    RETRY_TOP_UP_REFUND(TopUpResource.class, TopUpPolicies::retryRefund),

    /** Recover a Top-up whose workflow died: {@code ops} only. */
    RECOVER_TOP_UP(TopUpResource.class, TopUpPolicies::recover),

    /** Retry, or skip as settled by hand, a dispute's money step held for an operator. */
    DECIDE_DISPUTE_MONEY_STEP(DisputeResource.class, DisputePolicies::decideMoneyStep),

    /** Cancel a stale Pending Funding whose top-up never settled: {@code ops} only. */
    CANCEL_STALE_FUNDING(FundingResource.class, FundingPolicies::cancelStale),

    /** Read the admin summary's totals: {@code admin} only. */
    VIEW_SUMMARY(SummaryResource.class, SummaryPolicies::view);

    private final Class<? extends Resource> resourceType;
    private final Policy policy;
}
