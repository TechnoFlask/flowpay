package io.github.technoflask.flowpay.wallet.funding.api;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.funding.protocol.FindFunding;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code POST /v1/ops/fundings/{id}/cancel}: an operator cancels a Funding whose top-up's workflow
 * is gone. Stale Fundings are written straight to the table, opened two hours ago.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CancelStaleFundingAcceptanceTest {

    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @Autowired private MockMvcTester mvc;
    @Autowired private FundingRepository fundings;
    @Autowired private FindFunding findFunding;
    @Autowired private TestFundings testFundings;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;

    private Wallet wallet;
    private UUID operator;

    @BeforeEach
    void setUp() {
        wallet = TestWallets.provision(provision, tx);
        operator = UUID.randomUUID();
    }

    @Test
    void opsCancelsAStaleFundingAndARepeatAnswersTheSame() {
        UUID id = stale();

        MvcTestResult cancelled = cancel(opsToken(), id);

        assertThat(cancelled).hasStatusOk();
        assertThat(cancelled).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED");
        assertThat(status(id)).isEqualTo(FundingStatus.CANCELLED);
        assertThat(cancel(opsToken(), id)).hasStatusOk();
    }

    /** A role gate: the Funding's own Customer and admin, who moves nothing, both get 403. */
    @Test
    void onlyOpsMayCancel() {
        UUID id = stale();

        MvcTestResult customer = cancel(tokens.token(wallet.customerId()), id);
        MvcTestResult admin = cancel(tokens.token(operator, TestTokens.roles("admin")), id);

        assertThat(customer).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(customer).bodyJson().extractingPath("$.code").isEqualTo("WALLET_OPS_ONLY");
        assertThat(admin).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(status(id)).isEqualTo(FundingStatus.PENDING);
    }

    /** Younger than an hour, its workflow may still fund it: left alone. */
    @Test
    void aPendingFundingThatIsNotYetStaleIsAConflict() {
        Funding pending = testFundings.open(wallet, "100");

        MvcTestResult conflict = cancel(opsToken(), pending.id());

        assertThat(conflict).hasStatus(HttpStatus.CONFLICT);
        assertThat(conflict)
                .bodyJson()
                .extractingPath("$.code")
                .isEqualTo(FundingOpsController.NOT_STALE);
        assertThat(status(pending.id())).isEqualTo(FundingStatus.PENDING);
    }

    @Test
    void aSettledFundingIsAConflict() {
        Funding completed = testFundings.topUp(wallet, "100");

        assertThat(cancel(opsToken(), completed.id())).hasStatus(HttpStatus.CONFLICT);
        assertThat(status(completed.id())).isEqualTo(FundingStatus.COMPLETED);
    }

    @Test
    void aFundingThatDoesNotExistIsNotFound() {
        assertThat(cancel(opsToken(), UUID.randomUUID())).hasStatus(HttpStatus.NOT_FOUND);
    }

    /** A Pending Funding opened two hours ago, as one whose workflow died would be. */
    private UUID stale() {
        UUID id = UuidV7.generate();
        Instant opened = Instant.now().minus(Duration.ofHours(2)).truncatedTo(ChronoUnit.MICROS);
        fundings.insert(Funding.pending(id, wallet.id(), inr("100"), opened));
        return id;
    }

    private FundingStatus status(UUID id) {
        return findFunding.byId(id).orElseThrow().status();
    }

    private String opsToken() {
        return tokens.token(operator, TestTokens.roles("ops"));
    }

    private MvcTestResult cancel(String token, UUID id) {
        return mvc.post()
                .uri("/v1/ops/fundings/" + id + "/cancel")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange();
    }
}
