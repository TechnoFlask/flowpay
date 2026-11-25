package io.github.technoflask.flowpay.wallet.funding.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestHttp;
import io.github.technoflask.flowpay.wallet.TestHttp.Response;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code GET /v1/fundings/{id}} (S-18.11): the Funding, to its Wallet's owner only. Anyone else
 * gets exactly the answer for an id that does not exist, so the endpoint can't confirm another
 * Customer's top-up.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FundingAcceptanceTest {

    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private ProvisionWallet provision;
    @Autowired private TestFundings testFundings;
    @Autowired private TransactionTemplate tx;
    @Autowired private ObjectMapper json;

    private RestClient http;
    private Wallet asha;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        asha = TestWallets.provision(provision, tx);
    }

    @Test
    void showsAPendingFundingToItsOwner() {
        Funding pending = testFundings.open(asha, "500");

        JsonNode body = ok(funding(asha.customerId(), pending.id()));

        assertThat(body.get("id").asString()).isEqualTo(pending.id().toString());
        assertThat(body.get("amount").get("amount").asString()).isEqualTo("500.00");
        assertThat(body.get("amount").get("currency").asString()).isEqualTo("INR");
        assertThat(body.get("status").asString()).isEqualTo("PENDING");
        assertThat(body.get("declineReason").isNull()).isTrue();
        assertThat(body.get("limitValue").isNull()).isTrue();
        assertThat(body.get("createdAt").isNull()).isFalse();
        assertThat(body.get("settledAt").isNull()).isTrue();
    }

    @Test
    void showsACompletedFundingWithWhenItSettled() {
        Funding completed = testFundings.topUp(asha, "500");

        JsonNode body = ok(funding(asha.customerId(), completed.id()));

        assertThat(body.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(body.get("settledAt").isNull()).isFalse();
    }

    /** The caller's own Limit, so its reason and value are shown as recorded. */
    @Test
    void showsALimitDeclineWithTheLimitsValue() {
        Funding declined = testFundings.declined(asha, "50000.01");

        JsonNode body = ok(funding(asha.customerId(), declined.id()));

        assertThat(body.get("status").asString()).isEqualTo("DECLINED");
        assertThat(body.get("declineReason").asString())
                .isEqualTo("WALLET_FUNDING_MAXIMUM_EXCEEDED");
        assertThat(body.get("limitValue").get("amount").asString()).isEqualTo("50000.00");
    }

    /** 404, not 403: "not yours" and "no such Funding" look the same. */
    @Test
    void anotherCustomersFundingIsNotFoundLikeOneThatDoesNotExist() {
        Funding ashas = testFundings.open(asha, "500");
        Wallet ravi = TestWallets.provision(provision, tx);

        Response notTheirs = funding(ravi.customerId(), ashas.id());
        Response missing = funding(ravi.customerId(), UuidV7.generate());
        Response noWallet = funding(UUID.randomUUID(), ashas.id());

        assertThat(missing.status()).isEqualTo(404);
        assertThat(notTheirs.status()).isEqualTo(404);
        assertThat(noWallet.status()).isEqualTo(404);
        assertThat(problem(notTheirs)).isEqualTo(problem(missing));
        assertThat(problem(noWallet)).isEqualTo(problem(missing));
    }

    private Response funding(UUID caller, UUID id) {
        return http.get()
                .uri("/v1/fundings/" + id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(caller))
                .exchange(TestHttp::read);
    }

    /** The problem without what names the request ({@code instance}, {@code traceId}). */
    private JsonNode problem(Response response) {
        ObjectNode problem = (ObjectNode) json.readTree(response.body());
        problem.remove(List.of("instance", "traceId"));
        return problem;
    }

    private JsonNode ok(Response response) {
        assertThat(response.status()).isEqualTo(200);
        return json.readTree(response.body());
    }
}
