package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents;
import io.github.technoflask.flowpay.payment.topup.usecase.HandlePaymentEvent;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stripe's webhooks (S-16.10, S-20.8). A public path: no bearer token, only Stripe's signature over
 * the raw body, which is why the body is taken as a {@code String} and never parsed before it is
 * verified. Thin: verify, hand over, 200.
 *
 * <p>The status is read by Stripe's delivery system, not a person: 200 for everything we received,
 * including events we ignore or that contradict our data (a retry can't change them); 400 for a bad
 * or old signature; 5xx only when we failed, so Stripe retries ({@link
 * StripeWebhookExceptionHandler}).
 */
@RestController
@RequiredArgsConstructor
class StripeWebhookController {

    static final String PATH = "/webhooks/stripe";

    private final PaymentEvents events;
    private final HandlePaymentEvent handle;

    @PostMapping(PATH)
    ResponseEntity<Void> receive(
            @RequestBody String payload,
            @RequestHeader(name = "Stripe-Signature", required = false)
                    @Nullable String signature) {
        handle.handle(events.verify(payload, signature));
        return ResponseEntity.ok().build();
    }
}
