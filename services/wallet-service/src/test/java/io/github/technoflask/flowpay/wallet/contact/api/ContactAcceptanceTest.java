package io.github.technoflask.flowpay.wallet.contact.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.wallet.TestHttp;
import io.github.technoflask.flowpay.wallet.TestHttp.Response;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.contact.domain.Contact;
import io.github.technoflask.flowpay.wallet.contact.domain.ContactName;
import io.github.technoflask.flowpay.wallet.contact.usecase.NameHandle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** A Customer's own names for Handles, over HTTP. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ContactAcceptanceTest {

    private static final String NOBODY = "nobody.atall.00000@flowpay";

    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private ProvisionWallet provision;
    @Autowired private NameHandle nameHandle;
    @Autowired private TransactionTemplate tx;
    @Autowired private ObjectMapper json;

    private RestClient http;
    private Wallet asha;
    private Wallet ravi;
    private String ravisHandle;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        asha = TestWallets.provision(provision, tx);
        ravi = TestWallets.provision(provision, tx);
        ravisHandle = ravi.handle().value();
    }

    @Test
    void aNameIsKeptChangedAndRemoved() {
        assertThat(contacts(asha)).isEmpty();

        assertThat(name(asha, ravisHandle, "  Ravi  ").status()).isEqualTo(204);
        assertThat(contacts(asha)).containsExactly(ravisHandle + " is Ravi");

        assertThat(name(asha, ravisHandle, "रवि 🍕").status()).isEqualTo(204);
        assertThat(contacts(asha)).containsExactly(ravisHandle + " is रवि 🍕");

        assertThat(forget(asha, ravisHandle).status()).isEqualTo(204);
        assertThat(forget(asha, ravisHandle).status()).isEqualTo(204);
        assertThat(contacts(asha)).isEmpty();
    }

    @Test
    void nobodyElseSeesOrChangesIt() {
        name(asha, ravisHandle, "Ravi");
        name(ravi, ravisHandle, "Me");
        forget(ravi, ravisHandle);

        assertThat(contacts(ravi)).isEmpty();
        assertThat(contacts(asha)).containsExactly(ravisHandle + " is Ravi");
    }

    /** Any other answer would tell which Handles are real. */
    @Test
    void aHandleThatDoesNotExistIsAnsweredLikeOneThatDoes() {
        Response real = name(asha, ravisHandle, "Ravi");
        Response madeUp = name(asha, NOBODY, "Nobody");

        assertThat(madeUp.status()).isEqualTo(real.status()).isEqualTo(204);
        assertThat(madeUp.body()).isEqualTo(real.body());
        assertThat(contacts(asha)).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "two\nlines", "flip\u202Eed", "nul\u0000"})
    void aNameThatIsNotOneLineIsRefused(String name) {
        assertThat(name(asha, ravisHandle, name).status()).isEqualTo(422);
        assertThat(contacts(asha)).isEmpty();
    }

    @Test
    void aNameHasAtMostFortyCharacters() {
        assertThat(name(asha, ravisHandle, "🍕".repeat(40)).status()).isEqualTo(204);
        assertThat(name(asha, ravisHandle, "🍕".repeat(41)).status()).isEqualTo(422);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ravi", "Lucky.Comet.04217@flowpay", "a@flowpay", "a b c@flowpay"})
    void whatIsNotAHandleIsRefused(String handle) {
        assertThat(name(asha, handle, "Ravi").status()).isEqualTo(422);
        assertThat(forget(asha, handle).status()).isEqualTo(422);
    }

    @Test
    void thereIsAnEndToThem() {
        for (int i = 0; i < 500; i++) {
            Handle handle = new Handle("made.up.%05d@flowpay".formatted(i));
            nameHandle.name(asha.customerId(), new Contact(handle, new ContactName("No. " + i)));
        }

        Response oneMore = name(asha, ravisHandle, "Ravi");
        assertThat(oneMore.status()).isEqualTo(422);
        assertThat(code(oneMore)).isEqualTo("WALLET_TOO_MANY_CONTACTS");
        // One they have can still get another name.
        assertThat(name(asha, "made.up.00007@flowpay", "Seven").status()).isEqualTo(204);
        assertThat(contacts(asha)).hasSize(500).contains("made.up.00007@flowpay is Seven");
    }

    @Test
    void aCustomerWithoutAWalletIsToldToWait() {
        String token = tokens.token(UUID.randomUUID());

        assertThat(code(call(HttpMethod.GET, "", token, null))).isEqualTo("WALLET_NOT_PROVISIONED");
        assertThat(code(call(HttpMethod.PUT, "/" + NOBODY, token, "X")))
                .isEqualTo("WALLET_NOT_PROVISIONED");
    }

    private Response name(Wallet caller, String handle, String name) {
        return call(HttpMethod.PUT, "/" + handle, tokens.token(caller.customerId()), name);
    }

    private Response forget(Wallet caller, String handle) {
        return call(HttpMethod.DELETE, "/" + handle, tokens.token(caller.customerId()), null);
    }

    private List<String> contacts(Wallet caller) {
        Response response = call(HttpMethod.GET, "", tokens.token(caller.customerId()), null);
        assertThat(response.status()).isEqualTo(200);
        List<String> contacts = new ArrayList<>();
        for (JsonNode contact : json.readTree(response.body()).get("contacts")) {
            contacts.add(
                    contact.get("handle").asString() + " is " + contact.get("name").asString());
        }
        return contacts;
    }

    private String code(Response response) {
        return json.readTree(response.body()).get("code").asString();
    }

    private Response call(HttpMethod method, String path, String token, String name) {
        RestClient.RequestBodySpec request =
                http.method(method)
                        .uri("/v1/wallets/me/contacts" + path)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        if (name != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(Map.of("name", name));
        }
        return request.exchange(TestHttp::read);
    }
}
