package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.e2e.Customers.Customer;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

/**
 * The web app's path through the whole system: browser, gateway, the real Keycloak and the real
 * services (ADR-0015). gateway-service's own tests cover each rule, against stand-ins; this shows
 * the real ones agree with them.
 */
@ExtendWith(Stack.class)
class GatewayEndToEndTest {

    private static final String TRANSFERS = "/api/v1/transfers";
    private static final String ACTIVITY = "/api/v1/wallets/me/activity";

    @Test
    void aCustomerLogsInSendsMoneySeesItAndLogsOut() {
        Customer asha = Customers.withOpenWallet();
        Customer ravi = Customers.withOpenWallet();
        TopUps.funded(asha, "100.00");
        String ravisHandle = Wallets.handle(ravi);
        Browser browser = new Browser();

        browser.logIn(asha);
        HttpResponse<String> sent =
                browser.post(
                        TRANSFERS,
                        """
                        {"recipientHandle": "%s", "amount": "40.00", "currency": "INR"}
                        """
                                .formatted(ravisHandle),
                        Map.of("Idempotency-Key", UUID.randomUUID().toString()));

        assertThat(sent.statusCode()).as("the Transfer: %s", sent.body()).isEqualTo(201);
        String id = Browser.json(sent).get("id").asString();
        // The gateway's path for it, not wallet-service's own.
        assertThat(sent.headers().firstValue("Location")).contains(TRANSFERS + "/" + id);

        JsonNode newest = Browser.json(browser.get(ACTIVITY)).get("items").get(0);
        assertThat(newest.get("id").asString()).isEqualTo(id);
        assertThat(newest.get("direction").asString()).isEqualTo("OUT");
        assertThat(newest.get("counterpartyHandle").asString()).isEqualTo(ravisHandle);
        assertThat(Wallets.mainBalance(asha)).isEqualByComparingTo("60.00");
        assertThat(Wallets.mainBalance(ravi)).isEqualByComparingTo("40.00");

        String session = browser.cookie(Browser.SESSION);
        assertThat(browser.post("/logout", "", Map.of()).statusCode()).isEqualTo(204);
        browser.setCookie(Browser.SESSION, session);
        assertThat(browser.get(ACTIVITY).statusCode()).as("a copied cookie").isEqualTo(401);

        // How Keycloak's tokens start: {"alg" in base64.
        assertThat(asha.token()).startsWith("eyJhbGci");
        assertThat(browser.toldByGateway()).noneMatch(answer -> answer.contains("eyJhbGci"));
    }
}
