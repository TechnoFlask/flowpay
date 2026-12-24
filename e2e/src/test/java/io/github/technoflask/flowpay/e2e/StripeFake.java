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
     * Stripe's {@code charge.dispute.created} or {@code charge.dispute.closed} event for a dispute
     * on the PaymentIntent, not yet sent. {@code status} is Stripe's word: {@code needs_response},
     * {@code won}, {@code lost}.
     */
    static String disputeEvent(
            String type, String disputeId, String paymentIntentId, long minorUnits, String status) {
        long now = Instant.now().getEpochSecond();
        return """
                {"id": "evt_%s", "object": "event", "api_version": "2025-01-01", \
                "type": "%s", "created": %d, "data": {"object": \
                {"id": "%s", "object": "dispute", "amount": %d, "currency": "inr", \
                "payment_intent": "%s", "reason": "fraudulent", "status": "%s", "created": %d, \
                "evidence_details": {"due_by": %d}}}}
                """
                .formatted(
                        UUID.randomUUID().toString().replace("-", ""),
                        type,
                        now,
                        disputeId,
                        minorUnits,
                        paymentIntentId,
                        status,
                        now,
                        now + 7 * 24 * 3600)
                .strip();
    }

    /**
     * Signs the event with the top-up endpoint's secret and posts it to payment-service, as Stripe
     * does. The same payload again is Stripe resending the same event.
     */
    static int deliver(String payload) {
        return deliver("/webhooks/stripe", Stack.WEBHOOK_SECRET, payload);
    }

    /** {@link #deliver}, to the dispute endpoint, signed with its own secret. */
    static int deliverDispute(String payload) {
        return deliver("/webhooks/stripe/disputes", Stack.DISPUTE_WEBHOOK_SECRET, payload);
    }

    private static int deliver(String path, String secret, String payload) {
        return Http.postRaw(
                        Stack.PAYMENT + path,
                        payload,
                        Map.of("Stripe-Signature", sign(payload, secret, Instant.now())))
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
    private static String sign(String payload, String secret, Instant at) {
        long t = at.getEpochSecond();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((t + "." + payload).getBytes(StandardCharsets.UTF_8));
            return "t=" + t + ",v1=" + HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
