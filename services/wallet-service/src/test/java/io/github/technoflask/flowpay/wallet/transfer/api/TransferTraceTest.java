package io.github.technoflask.flowpay.wallet.transfer.api;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Outbox.OUTBOX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.testing.RecordingSpanExporter;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.wallet.TestHttp;
import io.github.technoflask.flowpay.wallet.TestHttp.Response;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundWallet;
import io.github.technoflask.flowpay.wallet.transfer.usecase.SendTransfer;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * wallet-service's hop of a Transfer's trace (#39): the request's span carries the Transfer's ID,
 * so Tempo can find the trace by it, and the Transfer's event leaves with that trace's {@code
 * traceparent}. Debezium copies the column into the Kafka header with the same connector settings
 * as kyc-service's, which {@code OutboxRelayTest} there proves; notification-service's {@code
 * TransferTraceTest} proves the consumer continues it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTracing
class TransferTraceTest {

    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @TestConfiguration
    static class Spans {

        @Bean
        RecordingSpanExporter recordingSpanExporter() {
            return new RecordingSpanExporter();
        }
    }

    @LocalServerPort private int port;
    @Autowired private ProvisionWallet provision;
    @Autowired private FundWallet fundWallet;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;
    @Autowired private ObjectMapper json;
    @Autowired private RecordingSpanExporter spans;

    private RestClient http;
    private Wallet asha;
    private Wallet ravi;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        asha = TestWallets.provision(provision, tx);
        ravi = TestWallets.provision(provision, tx);
        fundWallet.fund(asha.customerId(), Money.parse("1000", Currency.INR));
    }

    @Test
    void aCompletedTransfersSpanCarriesItsIdAndItsEventCarriesTheTrace() {
        String traceId = newTraceId();

        Response response = send(traceId, "250");

        assertThat(response.status()).isEqualTo(201);
        assertTraced(traceId, idOf(response));
    }

    @Test
    void aDeclinedTransferIsTracedTheSameWay() {
        String traceId = newTraceId();

        Response response = send(traceId, "50000.01");

        assertThat(response.status()).isEqualTo(422);
        assertTraced(traceId, idOf(response));
    }

    /** The Transfer's span is in the caller's trace, and so is its event. */
    private void assertTraced(String traceId, UUID transferId) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(
                        () ->
                                assertThat(
                                                spans.spansWith(
                                                        SendTransfer.TRANSFER_ID_ATTRIBUTE,
                                                        transferId.toString()))
                                        .extracting(SpanData::getTraceId)
                                        .containsOnly(traceId)
                                        .isNotEmpty());
        assertThat(
                        dsl.select(OUTBOX.TRACEPARENT)
                                .from(OUTBOX)
                                .where(OUTBOX.AGGREGATE_ID.eq(transferId))
                                .fetchOne(OUTBOX.TRACEPARENT))
                .startsWith("00-" + traceId + "-");
    }

    /** A Transfer from Asha to Ravi, continuing the caller's trace. */
    private Response send(String traceId, String amount) {
        return http.post()
                .uri("/v1/transfers")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(asha.customerId()))
                .header("Idempotency-Key", TestHttp.newKey())
                .header("traceparent", "00-" + traceId + "-00f067aa0ba902b7-01")
                .contentType(MediaType.APPLICATION_JSON)
                .body(
                        "{\"recipientHandle\":\""
                                + ravi.handle().value()
                                + "\",\"amount\":\""
                                + amount
                                + "\",\"currency\":\"INR\"}")
                .exchange(TestHttp::read);
    }

    /** The Transfer's ID, from a Completed one's body or a Declined one's problem. */
    private UUID idOf(Response response) {
        var body = json.readTree(response.body());
        var id = body.has("id") ? body.get("id") : body.get("transferId");
        return UUID.fromString(id.asString());
    }

    private static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
