package io.github.technoflask.flowpay.wallet.funding.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.jooq.Record;

/** Maps a {@code funding} row to a {@link Funding}; shared by the repository and the queries. */
final class FundingRows {

    private FundingRows() {}

    static Funding funding(Record row) {
        Currency currency = Currency.valueOf(row.get(FUNDING.CURRENCY));
        String reason = row.get(FUNDING.DECLINE_REASON);
        BigDecimal limitValue = row.get(FUNDING.LIMIT_VALUE);
        OffsetDateTime settledAt = row.get(FUNDING.SETTLED_AT);
        return new Funding(
                row.get(FUNDING.ID),
                row.get(FUNDING.WALLET_ID),
                new Money(row.get(FUNDING.AMOUNT), currency),
                FundingStatus.valueOf(row.get(FUNDING.STATUS)),
                reason == null ? null : FundingDeclineReason.valueOf(reason),
                limitValue == null ? null : new Money(limitValue, currency),
                row.get(FUNDING.JOURNAL_ENTRY_ID),
                row.get(FUNDING.CREATED_AT).toInstant(),
                settledAt == null ? null : settledAt.toInstant());
    }
}
