package io.github.technoflask.flowpay.wallet.limit.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * How much a Wallet has sent and received in Completed Transfers within its Limit Window: the
 * "used" of its Outflow and Inflow Limits. The Transfer checks and the owner's view of their Limits
 * both read it here, so what the Customer is shown and what is decided cannot differ.
 *
 * <p>A Transfer counts while {@code created_at > now − limitWindow}. There is deliberately no upper
 * bound: under the locks no other Transfer of the Wallet can commit, so every row there is one that
 * was decided first, and it must count even if its {@code created_at} is a little after this {@code
 * now} (another instance's clock, or one stepped back). An upper bound would drop it and let the
 * Limit be passed. Only Completed Transfers count: a Declined one moved no money. All of a Wallet's
 * Transfers are in its tier's currency, so the sum needs no currency filter, which keeps both
 * queries on their index alone.
 *
 * <p>This reads {@code transfer}'s columns from outside the Transfer feature: {@code status} and
 * {@code created_at}, the instant of the decision. A new Transfer status must be weighed here too.
 *
 * <p><b>Safe for a decision only after the Wallet's Ledger Accounts are locked.</b> Every Transfer
 * out of (or into) a Wallet locks its Main Balance, so once it is locked no other Transfer of the
 * Wallet can commit until this transaction ends. Under READ COMMITTED each statement sees what
 * committed before it ran, so a sum taken after the lock includes every Transfer that was ahead.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class WindowTotalsRepository {

    /**
     * Inlined, not bound: {@code ix_transfer_recipient_completed} is partial ({@code WHERE status =
     * 'COMPLETED'}), and Postgres can only match a partial index to a literal it sees in the plan.
     */
    private static final Condition COMPLETED = TRANSFER.STATUS.eq(DSL.inline("COMPLETED"));

    private final DSLContext dsl;

    /** The Wallet's Completed outgoing Transfers in the window ending at {@code now}. */
    public Money outflow(UUID walletId, LimitTier tier, Instant now) {
        return completedSum(TRANSFER.SENDER_WALLET_ID.eq(walletId), tier, now);
    }

    /** The Wallet's Completed incoming Transfers in the window ending at {@code now}. */
    public Money inflow(UUID walletId, LimitTier tier, Instant now) {
        return completedSum(TRANSFER.RECIPIENT_WALLET_ID.eq(walletId), tier, now);
    }

    private Money completedSum(Condition party, LimitTier tier, Instant now) {
        BigDecimal sum =
                dsl.select(DSL.coalesce(DSL.sum(TRANSFER.AMOUNT), BigDecimal.ZERO))
                        .from(TRANSFER)
                        .where(party)
                        .and(COMPLETED)
                        .and(TRANSFER.CREATED_AT.gt(Timestamps.toColumn(tier.windowStart(now))))
                        .fetchSingle()
                        .value1();
        return new Money(sum, tier.currency());
    }
}
