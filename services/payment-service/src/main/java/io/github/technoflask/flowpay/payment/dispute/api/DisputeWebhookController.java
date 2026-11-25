package io.github.technoflask.flowpay.payment.dispute.api;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeEvents;
import io.github.technoflask.flowpay.payment.dispute.usecase.HandleDisputeEvent;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stripe's dispute webhooks, on their own endpoint with their own signing secret. Like the top-up
 * endpoint: a public path authenticated only by Stripe's signature over the raw body; 200 for
 * everything received, 400 for a bad or old signature, 5xx only when we failed ({@link
 * DisputeWebhookExceptionHandler}).
 */
@RestController
@RequiredArgsConstructor
class DisputeWebhookController {

    static final String PATH = "/webhooks/stripe/disputes";

    private final DisputeEvents events;
    private final HandleDisputeEvent handle;

    @PostMapping(PATH)
    ResponseEntity<Void> receive(
            @RequestBody String payload,
            @RequestHeader(name = "Stripe-Signature", required = false)
                    @Nullable String signature) {
        handle.handle(events.verify(payload, signature));
        return ResponseEntity.ok().build();
    }
}
