package io.github.technoflask.flowpay.wallet.transfer.api;

import static io.github.technoflask.flowpay.wallet.jooq.tables.IdempotencyKey.IDEMPOTENCY_KEY;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.wallet.TestBarriers;
import io.github.technoflask.flowpay.wallet.TestHttp;
import io.github.technoflask.flowpay.wallet.TestHttp.Response;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundWallet;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * #36 over HTTP: a Customer sends a Transfer by Handle, both parties read it from their own side,
 * nobody else can, a retry with the same key moves the money once, and each refusal has its code.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TransferAcceptanceTest {

    private static final String TRANSFERS = "/v1/transfers";
    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private ProvisionWallet provision;
    @Autowired private FundWallet fundWallet;
    @Autowired private Ledger ledger;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;
    @Autowired private ObjectMapper json;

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
    void sendsByHandleAndBothPartiesReadItFromTheirSide() {
        Response sent = send(asha, key(), body(ravi.handle().value(), "250", "\"dinner\""));

        assertThat(sent.status()).isEqualTo(201);
        assertThat(sent.headers().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        JsonNode transfer = json.readTree(sent.body());
        UUID id = UUID.fromString(transfer.get("id").asString());
        assertThat(sent.headers().getLocation()).hasToString("/v1/transfers/" + id);
        assertThat(transfer.get("direction").asString()).isEqualTo("SENT");
        assertThat(transfer.get("counterpartyHandle").asString()).isEqualTo(ravi.handle().value());
        assertThat(transfer.get("amount").get("amount").asString()).isEqualTo("250.00");
        assertThat(transfer.get("note").asString()).isEqualTo("dinner");
        assertThat(transfer.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(transfer.get("declineReason").isNull()).isTrue();

        Response asSender = get(asha, id);
        assertThat(asSender.status()).isEqualTo(200);
        assertThat(json.readTree(asSender.body())).isEqualTo(transfer);

        Response asRecipient = get(ravi, id);
        assertThat(asRecipient.status()).isEqualTo(200);
        JsonNode received = json.readTree(asRecipient.body());
        assertThat(received.get("direction").asString()).isEqualTo("RECEIVED");
        assertThat(received.get("counterpartyHandle").asString()).isEqualTo(asha.handle().value());
        assertThat(received.get("note").asString()).isEqualTo("dinner");

        assertThat(mainBalance(asha)).isEqualTo("750.00");
        assertThat(mainBalance(ravi)).isEqualTo("250.00");
    }

    /**
     * Each party is shown the other's Handle as it was when the Transfer was made: a Customer who
     * changed their Handle to get away from someone doesn't have the new one shown on old
     * Transfers.
     */
    @Test
    void anOldTransferKeepsTheHandlesItWasMadeWith() {
        String raviOld = ravi.handle().value();
        String ashaOld = asha.handle().value();
        UUID id = idOf(send(asha, key(), body(raviOld, "10", null)));
        String suffix = UUID.randomUUID().toString().substring(24);
        TestWallets.changeHandle(ravi.id(), "ravi.new." + suffix + "@flowpay");
        TestWallets.changeHandle(asha.id(), "asha.new." + suffix + "@flowpay");

        assertThat(json.readTree(get(asha, id).body()).get("counterpartyHandle").asString())
                .isEqualTo(raviOld);
        assertThat(json.readTree(get(ravi, id).body()).get("counterpartyHandle").asString())
                .isEqualTo(ashaOld);
    }

    /** A Transfer is visible to its two parties only, and 404 is all a stranger learns. */
    @Test
    void aStrangerCannotTellATransferFromOneThatDoesNotExist() {
        Wallet stranger = TestWallets.provision(provision, tx);
        UUID id = idOf(send(asha, key(), body(ravi.handle().value(), "10", null)));

        Response theirs = get(stranger, id);
        Response missing = get(stranger, UUID.randomUUID());

        assertThat(theirs.status()).isEqualTo(404);
        assertThat(missing.status()).isEqualTo(404);
        assertThat(code(theirs)).isEqualTo(code(missing)).isEqualTo("NOT_FOUND");
        assertThat(withoutTraceId(theirs)).isEqualTo(withoutTraceId(missing));
    }

    /**
     * The recipient of a Declined Transfer is never told: reading it by id is a 404 like any
     * stranger's. Its sender reads it, with the reason they may see, never the precise one.
     */
    @Test
    void aDeclinedTransferIsTheSendersAloneAndHidesTheRecipientsState() {
        TestWallets.setStatus(ravi.id(), WalletStatus.FROZEN);
        String key = key();
        String request = body(ravi.handle().value(), "10", null);

        Response declined = send(asha, key, request);
        Response retry = send(asha, key, request);

        assertThat(declined.status()).isEqualTo(422);
        assertThat(declined.headers().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(code(declined)).isEqualTo("WALLET_RECIPIENT_CANNOT_RECEIVE");
        UUID id = UUID.fromString(json.readTree(declined.body()).get("transferId").asString());
        assertThat(retry.status()).isEqualTo(422);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(json.readTree(retry.body()).get("transferId").asString())
                .isEqualTo(id.toString());
        assertThat(dsl.fetchCount(TRANSFER, TRANSFER.SENDER_WALLET_ID.eq(asha.id()))).isEqualTo(1);
        assertThat(dsl.fetchSingle(TRANSFER, TRANSFER.ID.eq(id)).getDeclineReason())
                .isEqualTo("WALLET_RECIPIENT_NOT_OPEN");

        Response asSender = get(asha, id);
        assertThat(asSender.status()).isEqualTo(200);
        JsonNode view = json.readTree(asSender.body());
        assertThat(view.get("status").asString()).isEqualTo("DECLINED");
        assertThat(view.get("declineReason").asString())
                .isEqualTo("WALLET_RECIPIENT_CANNOT_RECEIVE");

        Response asRecipient = get(ravi, id);
        Response missing = get(ravi, UUID.randomUUID());
        assertThat(asRecipient.status()).isEqualTo(404);
        assertThat(withoutTraceId(asRecipient)).isEqualTo(withoutTraceId(missing));
        assertThat(mainBalance(asha)).isEqualTo("1000.00");
    }

    @Test
    void aRetryWithTheSameKeyMovesTheMoneyOnce() {
        String key = key();
        Response first = send(asha, key, body(ravi.handle().value(), "100", null));
        Response retry =
                send(
                        asha,
                        key,
                        "{ \"currency\": \"INR\", \"amount\": \"100\", \"recipientHandle\": \""
                                + ravi.handle().value()
                                + "\" }");

        assertThat(retry.status()).isEqualTo(201);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(retry.headers().getLocation()).isEqualTo(first.headers().getLocation());
        assertThat(json.readTree(retry.body())).isEqualTo(json.readTree(first.body()));
        assertThat(mainBalance(asha)).isEqualTo("900.00");
        assertThat(dsl.fetchCount(TRANSFER, TRANSFER.SENDER_WALLET_ID.eq(asha.id()))).isEqualTo(1);
    }

    /** The second waits on the first's key row, then replays it. */
    @Test
    void theSameKeyTwiceAtOnceMovesTheMoneyOnce() throws Exception {
        String key = key();
        String request = body(ravi.handle().value(), "100", null);
        CyclicBarrier start = new CyclicBarrier(2);
        List<CompletableFuture<Response>> both =
                List.of(
                        CompletableFuture.supplyAsync(() -> sendAfter(start, key, request)),
                        CompletableFuture.supplyAsync(() -> sendAfter(start, key, request)));

        CompletableFuture.allOf(both.toArray(CompletableFuture[]::new)).get(30, TimeUnit.SECONDS);

        assertThat(both).allSatisfy(r -> assertThat(r.get().status()).isEqualTo(201));
        assertThat(
                        both.stream()
                                .map(CompletableFuture::join)
                                .filter(
                                        r ->
                                                "true"
                                                        .equals(
                                                                r.headers()
                                                                        .getFirst(
                                                                                "Idempotent-Replayed"))))
                .hasSize(1);
        assertThat(mainBalance(asha)).isEqualTo("900.00");
        assertThat(dsl.fetchCount(TRANSFER, TRANSFER.SENDER_WALLET_ID.eq(asha.id()))).isEqualTo(1);
    }

    @Test
    void theHandleIgnoresCaseAndSurroundingSpaces() {
        String typed = "  " + ravi.handle().value().toUpperCase() + " ";

        Response sent = send(asha, key(), body(typed, "1", null));

        assertThat(sent.status()).isEqualTo(201);
        assertThat(json.readTree(sent.body()).get("counterpartyHandle").asString())
                .isEqualTo(ravi.handle().value());
    }

    @Test
    void insufficientMainBalanceIsTheSendersOwnReason() {
        Response declined = send(asha, key(), body(ravi.handle().value(), "1000.01", null));

        assertThat(declined.status()).isEqualTo(422);
        assertThat(code(declined)).isEqualTo("WALLET_INSUFFICIENT_MAIN_BALANCE");
    }

    /**
     * Checked before the balance and the locks, so the sender needs no money to hit it; the sender
     * is told their own Limit's value.
     */
    @Test
    void aboveTheTransferMaximumIsTheSendersOwnReasonWithItsValue() {
        Response declined = send(asha, key(), body(ravi.handle().value(), "50000.01", null));

        assertThat(declined.status()).isEqualTo(422);
        assertThat(code(declined)).isEqualTo("WALLET_TRANSFER_MAXIMUM_EXCEEDED");
        JsonNode limit = json.readTree(declined.body()).get("limitValue");
        assertThat(limit.get("amount").asString()).isEqualTo("50000.00");
        assertThat(limit.get("currency").asString()).isEqualTo("INR");
    }

    /** A recipient-side Limit stays hidden: the generic code, and no Limit value of theirs. */
    @Test
    void aRecipientsBalanceCapIsHiddenBehindTheGenericCode() {
        Wallet full = TestWallets.funded(provision, tx, fundWallet, "200000");

        Response declined = send(asha, key(), body(full.handle().value(), "1", null));

        assertThat(declined.status()).isEqualTo(422);
        assertThat(code(declined)).isEqualTo("WALLET_RECIPIENT_CANNOT_RECEIVE");
        assertThat(json.readTree(declined.body()).has("limitValue")).isFalse();
    }

    /**
     * Through the API, so each request runs in the idempotency transaction: its READ COMMITTED is
     * what lets the Outflow sum after the lock see Transfers that committed while it waited. Eight
     * requests with ₹5,000 of Outflow left: exactly five go through.
     */
    @Test
    void concurrentRequestsStopExactlyAtTheOutflowLimit() throws Exception {
        Wallet sender = TestWallets.funded(provision, tx, fundWallet, "200000");
        assertThat(send(sender, key(), body(ravi.handle().value(), "50000", null)).status())
                .isEqualTo(201);
        assertThat(send(sender, key(), body(ravi.handle().value(), "45000", null)).status())
                .isEqualTo(201);
        List<Supplier<Response>> requests = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String to = TestWallets.provision(provision, tx).handle().value();
            requests.add(() -> send(sender, key(), body(to, "1000", null)));
        }

        List<Response> responses = TestBarriers.runAtOnce(requests);

        assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(5);
        assertThat(responses)
                .filteredOn(r -> r.status() != 201)
                .hasSize(3)
                .allSatisfy(r -> assertThat(code(r)).isEqualTo("WALLET_OUTFLOW_LIMIT_EXCEEDED"));
    }

    /** Not a Transfer, so nothing is kept under the key and a retry runs afresh. */
    @Test
    void aCallerWithoutAWalletIsAConflictThatIsNotStored() {
        UUID noWallet = UUID.randomUUID();

        Response response = post(noWallet, key(), body(ravi.handle().value(), "1", null));

        assertThat(response.status()).isEqualTo(409);
        assertThat(code(response)).isEqualTo("WALLET_NOT_PROVISIONED");
        assertThat(dsl.fetchCount(IDEMPOTENCY_KEY, IDEMPOTENCY_KEY.CUSTOMER_ID.eq(noWallet)))
                .isZero();
    }

    @Test
    void anUnknownHandleIsNotFoundAndNotStored() {
        Response response = send(asha, key(), body("no.such.99999@flowpay", "1", null));

        assertThat(response.status()).isEqualTo(404);
        assertThat(code(response)).isEqualTo("WALLET_HANDLE_NOT_FOUND");
        assertThat(
                        dsl.fetchCount(
                                IDEMPOTENCY_KEY, IDEMPOTENCY_KEY.CUSTOMER_ID.eq(asha.customerId())))
                .isZero();
    }

    @Test
    void sendingToYourselfIsRefused() {
        Response response = send(asha, key(), body(asha.handle().value(), "1", null));

        assertThat(response.status()).isEqualTo(422);
        assertThat(code(response)).isEqualTo("WALLET_SELF_TRANSFER");
        assertThat(
                        dsl.fetchCount(
                                IDEMPOTENCY_KEY, IDEMPOTENCY_KEY.CUSTOMER_ID.eq(asha.customerId())))
                .isZero();
        assertThat(dsl.fetchCount(TRANSFER, TRANSFER.SENDER_WALLET_ID.eq(asha.id()))).isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // No @flowpay
                "{\"recipientHandle\":\"lucky.comet.04217\",\"amount\":\"1\",\"currency\":\"INR\"}",
                "{\"amount\":\"1\",\"currency\":\"INR\"}",
                "{\"recipientHandle\":\"HANDLE\",\"amount\":\"0\",\"currency\":\"INR\"}",
                "{\"recipientHandle\":\"HANDLE\",\"amount\":\"1.001\",\"currency\":\"INR\"}",
                "{\"recipientHandle\":\"HANDLE\",\"amount\":\"1\",\"currency\":\"USD\"}",
                "{\"recipientHandle\":\"HANDLE\",\"amount\":\"1\"}",
                "{\"recipientHandle\":\"HANDLE\",\"amount\":\"1\",\"currency\":\"INR\","
                        + "\"note\":\"two\\nlines\"}",
                "{\"recipientHandle\":\"HANDLE\",\"amount\":\"1\",\"currency\":\"INR\","
                        + "\"note\":\"NOTE_101\"}"
            })
    void anInvalidRequestIsRefusedAndSendsNothing(String template) {
        String request =
                template.replace("HANDLE", ravi.handle().value())
                        .replace("NOTE_101", "a".repeat(101));

        Response response = send(asha, key(), request);

        assertThat(response.status()).isEqualTo(422);
        assertThat(code(response)).isEqualTo("VALIDATION_FAILED");
        assertThat(dsl.fetchCount(TRANSFER, TRANSFER.SENDER_WALLET_ID.eq(asha.id()))).isZero();
    }

    @Test
    void aNoteOfAHundredEmojiFits() {
        Response sent =
                send(asha, key(), body(ravi.handle().value(), "1", "\"" + "🍕".repeat(100) + "\""));

        assertThat(sent.status()).isEqualTo(201);
    }

    @Test
    void anAmountAsAJsonNumberIsRefused() {
        Response response =
                send(
                        asha,
                        key(),
                        "{\"recipientHandle\":\""
                                + ravi.handle().value()
                                + "\",\"amount\":100,\"currency\":\"INR\"}");

        assertThat(response.status()).isEqualTo(400);
    }

    private Response sendAfter(CyclicBarrier start, String key, String request) {
        TestBarriers.awaitAll(start);
        return send(asha, key, request);
    }

    private Response send(Wallet from, String key, String request) {
        return post(from.customerId(), key, request);
    }

    private Response post(UUID customer, String key, String request) {
        return http.post()
                .uri(TRANSFERS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(customer))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .exchange(TestHttp::read);
    }

    private Response get(Wallet caller, UUID id) {
        return http.get()
                .uri(TRANSFERS + "/" + id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(caller.customerId()))
                .exchange(TestHttp::read);
    }

    private UUID idOf(Response response) {
        assertThat(response.status()).isEqualTo(201);
        return UUID.fromString(json.readTree(response.body()).get("id").asString());
    }

    /** A problem body without its per-request {@code traceId} and {@code instance}. */
    private JsonNode withoutTraceId(Response response) {
        tools.jackson.databind.node.ObjectNode body =
                (tools.jackson.databind.node.ObjectNode) json.readTree(response.body());
        body.remove("traceId");
        body.remove("instance");
        return body;
    }

    private String code(Response response) {
        return json.readTree(response.body()).get("code").asString();
    }

    private String mainBalance(Wallet wallet) {
        return ledger.mainBalance(wallet.id()).toPlainString();
    }

    /**
     * @param note a JSON value (a quoted string), or null to leave it out
     */
    private static String body(String handle, String amount, String note) {
        return "{\"recipientHandle\":\""
                + handle
                + "\",\"amount\":\""
                + amount
                + "\",\"currency\":\"INR\""
                + (note == null ? "" : ",\"note\":" + note)
                + "}";
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }
}
