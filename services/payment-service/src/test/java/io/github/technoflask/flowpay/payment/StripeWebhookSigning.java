package io.github.technoflask.flowpay.payment;

import com.stripe.Stripe;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Stripe events for tests, built and signed exactly as Stripe sends them. */
public final class StripeWebhookSigning {

    private StripeWebhookSigning() {}

    public static String newEventId() {
        return "evt_" + UUID.randomUUID().toString().replace("-", "");
    }

    /** An event wrapping {@code object}, in the API version the SDK was built for. */
    public static String event(String eventId, String type, String object) {
        return """
               {"id": "%s", "object": "event", "api_version": "%s", "type": "%s",
                "created": %d, "data": {"object": %s}}
               """
                .formatted(
                        eventId, Stripe.API_VERSION, type, Instant.now().getEpochSecond(), object);
    }

    /** Stripe's scheme: {@code t=<unix>,v1=hex(HMAC-SHA256(secret, "<unix>.<payload>"))}. */
    public static String sign(String payload, Instant at, String secret) {
        long t = at.getEpochSecond();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((t + "." + payload).getBytes(StandardCharsets.UTF_8));
            return "t=" + t + ",v1=" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }
}
