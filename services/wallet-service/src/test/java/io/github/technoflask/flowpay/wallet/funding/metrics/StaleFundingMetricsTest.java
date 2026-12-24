package io.github.technoflask.flowpay.wallet.funding.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The stale-Funding gauge against the wallet database, its clock moved instead of the Funding. The
 * count is over every Wallet, so each check compares two readings around this test's Funding.
 */
@SpringBootTest
class StaleFundingMetricsTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private FundingRepository fundings;
    @Autowired private TestFundings testFundings;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;

    @Test
    void aPendingFundingBecomesStaleAnHourAfterOpening() {
        Wallet wallet = TestWallets.provision(provision, tx);
        Funding pending = testFundings.open(wallet, "100");
        Instant opened = pending.createdAt();

        double justBefore = staleAt(opened.plus(Funding.STALE_AFTER));
        double justAfter = staleAt(opened.plus(Funding.STALE_AFTER).plusMillis(1));

        assertThat(justAfter - justBefore).isEqualTo(1);
    }

    @Test
    void aSettledFundingIsNeverStale() {
        Wallet wallet = TestWallets.provision(provision, tx);
        Funding completed = testFundings.topUp(wallet, "100");
        Instant stale = completed.createdAt().plus(Funding.STALE_AFTER);

        assertThat(staleAt(stale.plusMillis(1))).isEqualTo(staleAt(stale));
    }

    @Test
    void registersOneGauge() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        new StaleFundingMetrics(fundings, Clock.systemUTC()).bindTo(registry);

        assertThat(registry.get(StaleFundingMetrics.METRIC).gauge().value()).isNotNaN();
    }

    private double staleAt(Instant now) {
        return new StaleFundingMetrics(fundings, Clock.fixed(now, ZoneOffset.UTC)).stale();
    }
}
