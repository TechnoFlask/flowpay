package io.github.technoflask.flowpay.wallet.funding.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jooq.Record;

/** Maps a {@code funding} row to a {@link Funding}; shared by the repository and the queries. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class FundingRows {

    static Funding funding(Record row) {
        Currency currency = row.get(FUNDING.CURRENCY);
        BigDecimal limitValue = row.get(FUNDING.LIMIT_VALUE);
        return new Funding(
                row.get(FUNDING.ID),
                row.get(FUNDING.WALLET_ID),
                new Money(row.get(FUNDING.AMOUNT), currency),
                row.get(FUNDING.STATUS),
                row.get(FUNDING.DECLINE_REASON),
                limitValue == null ? null : new Money(limitValue, currency),
                row.get(FUNDING.JOURNAL_ENTRY_ID),
                row.get(FUNDING.CREATED_AT),
                row.get(FUNDING.SETTLED_AT));
    }
}
