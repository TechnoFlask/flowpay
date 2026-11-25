package io.github.technoflask.flowpay.e2e;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The test's side of the fake Stripe (S-25.4). WireMock answers payment-service's API calls but
 * sends no webhooks, so the test builds Stripe's event and signs it as Stripe does; it also asks
 * WireMock what payment-service sent.
 */
final class StripeFake {

    private StripeFake() {}

    /** Stripe's {@code payment_intent.succeeded} event for the PaymentIntent, not yet sent. */
    static String paymentSucceeded(String paymentIntentId, UUID topUpId, long paise) {
        return """
                {"id": "evt_%s", "object": "event", "api_version": "2025-01-01", \
                "type": "payment_intent.succeeded", "created": %d, "data": {"object": \
                {"id": "%s", "object": "payment_intent", "amount": %d, "currency": "inr", \
                "status": "succeeded", "metadata": {"top_up_id": "%s"}}}}
                """
                .formatted(
                        UUID.randomUUID().toString().replace("-", ""),
                        Instant.now().getEpochSecond(),
                        paymentIntentId,
                        paise,
                        topUpId)
                .strip();
    }

    /**
     * Signs the event with the endpoint's secret and posts it to payment-service, as Stripe does.
     * The same payload again is Stripe resending the same event.
     */
    static int deliver(String payload) {
        return Http.postRaw(
                        Stack.PAYMENT + "/webhooks/stripe",
                        payload,
                        Map.of("Stripe-Signature", sign(payload, Instant.now())))
                .status();
    }

    /** How many requests payment-service made to Stripe with this method and URL. */
    static int requestsTo(String method, String url) {
        Http.Response count =
                Http.postRaw(
                        Stack.STRIPE + "/__admin/requests/count",
                        """
                        {"method": "%s", "url": "%s"}
                        """
                                .formatted(method, url),
                        Map.of());
        return count.body().get("count").asInt();
    }

    /** How many PaymentIntents payment-service asked Stripe for, for this top-up. */
    static int paymentIntentsCreatedFor(UUID topUpId) {
        Http.Response count =
                Http.postRaw(
                        Stack.STRIPE + "/__admin/requests/count",
                        """
                        {"method": "POST", "url": "/v1/payment_intents",
                         "headers": {"Idempotency-Key": {"equalTo": "%s"}}}
                        """
                                .formatted(topUpId),
                        Map.of());
        return count.body().get("count").asInt();
    }

    /** Stripe's scheme: {@code t=<unix>,v1=hex(HMAC-SHA256(secret, "<unix>.<payload>"))}. */
    private static String sign(String payload, Instant at) {
        long t = at.getEpochSecond();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(
                    new SecretKeySpec(
                            Stack.WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((t + "." + payload).getBytes(StandardCharsets.UTF_8));
            return "t=" + t + ",v1=" + HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
