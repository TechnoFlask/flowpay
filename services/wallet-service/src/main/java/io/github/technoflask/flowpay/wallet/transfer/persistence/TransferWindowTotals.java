package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.limit.domain.WindowTotals;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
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
 * Transfer's answer to {@link WindowTotals}: the sum of a Wallet's Completed Transfers whose {@code
 * created_at} (the instant of the decision) is after {@code since}. Only Completed ones count: a
 * Declined Transfer moved no money. All of a Wallet's Transfers are in its tier's currency, so the
 * sum needs no currency filter, which keeps both queries on their index alone. See {@link
 * WindowTotals} for why there is no upper bound and when the result is safe to decide on.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class TransferWindowTotals implements WindowTotals {

    /**
     * Inlined, not bound: {@code ix_transfer_recipient_completed} is partial ({@code WHERE status =
     * 'COMPLETED'}), and Postgres can only match a partial index to a literal it sees in the plan.
     */
    private static final Condition COMPLETED =
            TRANSFER.STATUS.eq(DSL.inline(TransferStatus.COMPLETED.name()));

    private final DSLContext dsl;

    @Override
    public Money outflowSince(UUID walletId, Instant since, Currency currency) {
        return completedSum(TRANSFER.SENDER_WALLET_ID.eq(walletId), since, currency);
    }

    @Override
    public Money inflowSince(UUID walletId, Instant since, Currency currency) {
        return completedSum(TRANSFER.RECIPIENT_WALLET_ID.eq(walletId), since, currency);
    }

    private Money completedSum(Condition party, Instant since, Currency currency) {
        BigDecimal sum =
                dsl.select(DSL.coalesce(DSL.sum(TRANSFER.AMOUNT), BigDecimal.ZERO))
                        .from(TRANSFER)
                        .where(party)
                        .and(COMPLETED)
                        .and(TRANSFER.CREATED_AT.gt(Timestamps.toColumn(since)))
                        .fetchSingle()
                        .value1();
        return new Money(sum, currency);
    }
}
