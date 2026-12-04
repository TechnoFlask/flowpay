package io.github.technoflask.flowpay.e2e;

import static io.github.technoflask.flowpay.e2e.TopUps.awaitState;
import static io.github.technoflask.flowpay.e2e.TopUps.funding;
import static io.github.technoflask.flowpay.e2e.TopUps.paidEvent;
import static io.github.technoflask.flowpay.e2e.TopUps.read;
import static io.github.technoflask.flowpay.e2e.TopUps.start;
import static io.github.technoflask.flowpay.e2e.Wallets.handle;
import static io.github.technoflask.flowpay.e2e.Wallets.mainBalance;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.e2e.Customers.Customer;
import io.github.technoflask.flowpay.e2e.TopUps.TopUp;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

/**
 * Card top-ups across the real services (#56, S-25.4, S-25.6): payment-service and wallet-service
 * in containers, a real Temporal server between them, Postgres, Kafka, Debezium, Keycloak and
 * notification-service; only Stripe is fake (WireMock behind the real Stripe SDK, and webhooks the
 * test signs). The paid one also reaches the Customer's Inbox. What the per-service tests can't
 * show: the services, the workflow engine and the Stripe adapter working together.
 */
@ExtendWith(Stack.class)
class TopUpEndToEndTest {

    @Test
    void aPaidTopUpFundsTheWalletExactlyOnce() {
        Customer asha = Customers.withOpenWallet();
        BigDecimal before = mainBalance(asha);

        TopUp topUp = start(asha, "100.00");
        assertThat(StripeFake.paymentIntentsCreatedFor(topUp.id())).isEqualTo(1);

        String event = paidEvent(topUp);
        assertThat(StripeFake.deliver(event)).isEqualTo(200);
        awaitState(asha, topUp, "FUNDED", TopUps.FUNDING);
        // Stripe resends: the same event again moves nothing.
        assertThat(StripeFake.deliver(event)).isEqualTo(200);

        assertThat(funding(asha, topUp).get("status").asString()).isEqualTo("COMPLETED");
        assertThat(mainBalance(asha)).isEqualByComparingTo(before.add(new BigDecimal("100.00")));
        // Every Notification so far, and the Funding's only once.
        Inbox.awaitExactly(
                asha,
                "Your identity is verified. We're setting up your FlowPay Wallet now.",
                "Your Wallet is ready. Your Handle is " + handle(asha) + ": share it to get paid.",
                "₹100.00 was added to your Wallet.");
    }

    /**
     * A decline happens between the Customer and Stripe; nothing reaches us. The Top-up keeps
     * waiting with the same PaymentIntent, and the retry's success funds it once.
     */
    @Test
    void aDeclineChangesNothingAndTheRetryFundsOnce() throws InterruptedException {
        Customer ravi = Customers.withOpenWallet();
        BigDecimal before = mainBalance(ravi);
        TopUp topUp = start(ravi, "100.00");

        Thread.sleep(3_000); // the declined attempt, invisible to FlowPay
        JsonNode waiting = read(ravi, topUp);
        assertThat(waiting.get("state").asString()).isEqualTo("AWAITING_PAYMENT");
        assertThat(waiting.get("clientSecret").asString()).isEqualTo(topUp.clientSecret());
        assertThat(funding(ravi, topUp).get("status").asString()).isEqualTo("PENDING");
        assertThat(mainBalance(ravi)).isEqualByComparingTo(before);

        assertThat(StripeFake.deliver(paidEvent(topUp))).isEqualTo(200);
        awaitState(ravi, topUp, "FUNDED", TopUps.FUNDING);

        assertThat(StripeFake.paymentIntentsCreatedFor(topUp.id())).isEqualTo(1);
        assertThat(mainBalance(ravi)).isEqualByComparingTo(before.add(new BigDecimal("100.00")));
    }

    /** Nobody pays: after the window, Stripe is asked to cancel, then the Funding is released. */
    @Test
    void anUnpaidTopUpIsCancelledAfterThePaymentWindow() {
        Customer meera = Customers.withOpenWallet();
        TopUp topUp = start(meera, "100.00");

        awaitState(meera, topUp, "CANCELLED", Stack.PAYMENT_WINDOW.plusSeconds(45));

        assertThat(funding(meera, topUp).get("status").asString()).isEqualTo("CANCELLED");
        assertThat(
                        StripeFake.requestsTo(
                                "POST",
                                "/v1/payment_intents/" + topUp.paymentIntentId() + "/cancel"))
                .isEqualTo(1);
        assertThat(read(meera, topUp).get("clientSecret").isNull()).isTrue();
    }
}
