package io.github.technoflask.flowpay.wallet.limit.persistence;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import java.time.Duration;
import org.jooq.types.DayToSecond;
import org.jooq.types.YearToMonth;
import org.jooq.types.YearToSecond;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** {@link LimitTierRepository} against the migrated database, as wallet_app. */
@SpringBootTest
class LimitTierRepositoryTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private LimitTierRepository limitTiers;

    /** The REGULAR amounts and window, as V3 seeds them and V4 adds the Funding Limits. */
    @Test
    void readsTheSeededRegularTier() {
        LimitTier regular = limitTiers.get(LimitTierName.REGULAR);

        assertThat(regular.name()).isEqualTo(LimitTierName.REGULAR);
        assertThat(regular.currency()).isEqualTo(Currency.INR);
        assertThat(regular.transferMaximum()).isEqualTo(inr("50000.00"));
        assertThat(regular.outflowLimit()).isEqualTo(inr("100000.00"));
        assertThat(regular.inflowLimit()).isEqualTo(inr("200000.00"));
        assertThat(regular.balanceCap()).isEqualTo(inr("200000.00"));
        assertThat(regular.fundingMaximum()).isEqualTo(inr("50000.00"));
        assertThat(regular.fundingLimit()).isEqualTo(inr("100000.00"));
        assertThat(regular.limitWindow()).isEqualTo(Duration.ofHours(24));
    }

    @Test
    void anUnknownTierIsEmptyToFindAndAnErrorToGet() {
        LimitTierName unknown = new LimitTierName("NO_SUCH_TIER");

        assertThat(limitTiers.find(unknown)).isEmpty();
        assertThatIllegalStateException().isThrownBy(() -> limitTiers.get(unknown));
    }

    @Test
    void aWindowInDaysAndHoursIsExact() {
        YearToSecond dayAndAHalf = new YearToSecond(new YearToMonth(), new DayToSecond(1, 12));

        assertThat(LimitTierRepository.window(dayAndAHalf)).isEqualTo(Duration.ofHours(36));
    }

    /** A month has no fixed length, so it is refused rather than approximated. */
    @Test
    void aWindowInMonthsIsRefused() {
        YearToSecond aMonth = new YearToSecond(new YearToMonth(0, 1), new DayToSecond());

        assertThatIllegalStateException().isThrownBy(() -> LimitTierRepository.window(aMonth));
    }
}
