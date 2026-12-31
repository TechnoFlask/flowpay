package io.github.technoflask.flowpay.wallet.wallet.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.wallet.MutableClock;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestHttp;
import io.github.technoflask.flowpay.wallet.TestHttp.Response;
import io.github.technoflask.flowpay.wallet.TestLedger;
import io.github.technoflask.flowpay.wallet.TestMoney;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.dispute.usecase.HoldForDispute;
import io.github.technoflask.flowpay.wallet.dispute.usecase.ResolveDisputeHold;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.transfer.usecase.SendTransfer;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * What came in and went out each month, over HTTP. Every test starts on 31 January 2026, one second
 * before midnight in India.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MutableClock.Config.class)
class MonthTotalsAcceptanceTest {

    private static final Instant JUST_BEFORE_FEBRUARY = Instant.parse("2026-01-31T18:29:59Z");
    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private ProvisionWallet provision;
    @Autowired private TestFundings testFundings;
    @Autowired private TestLedger ledger;
    @Autowired private SendTransfer sendTransfer;
    @Autowired private HoldForDispute holdForDispute;
    @Autowired private ResolveDisputeHold resolveDisputeHold;
    @Autowired private TransactionTemplate tx;
    @Autowired private MutableClock clock;
    @Autowired private ObjectMapper json;

    private RestClient http;
    private Wallet asha;
    private Wallet ravi;

    @BeforeEach
    void setUp() {
        clock.advance(Duration.between(clock.instant(), JUST_BEFORE_FEBRUARY));
        http = RestClient.create("http://localhost:" + port);
        asha = TestWallets.provision(provision, tx);
        ravi = TestWallets.provision(provision, tx);
    }

    @Test
    void aMonthStartsAtMidnightInIndia() {
        testFundings.fund(asha, "1000");
        clock.advance(Duration.ofSeconds(1));
        send(asha, ravi, "250.50");

        assertThat(months(asha))
                .containsExactly(
                        "2026-02 in 0.00 out 250.50 net -250.50",
                        "2026-01 in 1000.00 out 0.00 net 1000.00");
    }

    /** Both halves of a Transfer: out for the sender, in for the recipient, and nobody else's. */
    @Test
    void addsUpBothDirectionsForTheCallerAlone() {
        testFundings.fund(asha, "1000");
        testFundings.fund(ravi, "70");
        send(asha, ravi, "300");
        send(asha, ravi, "200");
        send(ravi, asha, "40");

        assertThat(months(asha)).containsExactly("2026-01 in 1040.00 out 500.00 net 540.00");
        assertThat(months(ravi)).containsExactly("2026-01 in 570.00 out 40.00 net 530.00");
    }

    @Test
    void whatNeverMovedMoneyIsNotCounted() {
        testFundings.fund(asha, "100");
        send(asha, ravi, "5000");
        testFundings.declined(asha, "50000.01");
        testFundings.open(asha, "500");

        assertThat(months(asha)).containsExactly("2026-01 in 100.00 out 0.00 net 100.00");
        assertThat(months(ravi)).isEmpty();
    }

    @Test
    void aWonDisputeGoesOutInOneMonthAndComesBackInTheNext() {
        Funding topUp = testFundings.topUp(asha, "500");
        holdForDispute.hold("du_months_" + topUp.id(), topUp.id(), TestMoney.inr("300"));
        clock.advance(Duration.ofSeconds(1));
        resolveDisputeHold.release("du_months_" + topUp.id());

        assertThat(months(asha))
                .containsExactly(
                        "2026-02 in 300.00 out 0.00 net 300.00",
                        "2026-01 in 500.00 out 300.00 net 200.00");
    }

    @Test
    void theNetOfEveryMonthAddsUpToTheBalance() {
        testFundings.fund(asha, "1000");
        for (String amount : List.of("10.01", "99.99", "0.50", "333.33")) {
            send(asha, ravi, amount);
            clock.advance(Duration.ofDays(31));
            send(ravi, asha, "0.25");
        }

        Money sum = Money.zero(Currency.INR);
        for (JsonNode month : read(asha)) {
            sum = sum.plus(TestMoney.inr(amount(month, "net")));
        }

        assertThat(read(asha)).hasSize(5);
        assertThat(sum).isEqualTo(ledger.mainBalance(asha.id()));
    }

    @Test
    void aCustomerWithoutAWalletIsToldToWait() {
        Response response = get(UUID.randomUUID());

        assertThat(response.status()).isEqualTo(409);
        assertThat(json.readTree(response.body()).get("code").asString())
                .isEqualTo("WALLET_NOT_PROVISIONED");
    }

    private void send(Wallet from, Wallet to, String amount) {
        sendTransfer.send(from.customerId(), to.handle(), TestMoney.inr(amount), null);
    }

    private List<String> months(Wallet caller) {
        List<String> months = new ArrayList<>();
        for (JsonNode month : read(caller)) {
            months.add(
                    "%s in %s out %s net %s"
                            .formatted(
                                    month.get("month").asString(),
                                    amount(month, "in"),
                                    amount(month, "out"),
                                    amount(month, "net")));
        }
        return months;
    }

    private static String amount(JsonNode month, String name) {
        assertThat(month.get(name).get("currency").asString()).isEqualTo("INR");
        return month.get(name).get("amount").asString();
    }

    private JsonNode read(Wallet caller) {
        Response response = get(caller.customerId());
        assertThat(response.status()).isEqualTo(200);
        return json.readTree(response.body()).get("months");
    }

    private Response get(UUID customerId) {
        return http.get()
                .uri("/v1/wallets/me/months")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(customerId))
                .exchange(TestHttp::read);
    }
}
