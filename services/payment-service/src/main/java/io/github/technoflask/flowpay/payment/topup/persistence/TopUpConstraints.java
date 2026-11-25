package io.github.technoflask.flowpay.payment.topup.persistence;

import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.EXPECTED;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.INVARIANT_BREACH;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.VALIDATION_GAP;
import static java.util.Map.entry;

import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * payment's constraint registry (ADR-0007), as listed in {@code docs/schema.md}. The Validation
 * gaps are the CHECKs on what a client sends (the key, the amount), which Java validates first.
 * Breaches are listed although they are the default, so each has been given a category on purpose.
 */
@Configuration(proxyBeanMethods = false)
public class TopUpConstraints {

    static final Map<String, ConstraintCategory> CATEGORIES =
            Map.ofEntries(
                    // Never raised: the insert uses ON CONFLICT ON CONSTRAINT on it (S-19.2).
                    entry("uq_top_up_idempotency_key", EXPECTED),
                    entry("ck_top_up_idempotency_key", VALIDATION_GAP),
                    entry("ck_top_up_amount", VALIDATION_GAP),
                    entry("ck_top_up_currency", VALIDATION_GAP),
                    entry("pk_top_up", INVARIANT_BREACH),
                    entry("uq_top_up_payment_intent", INVARIANT_BREACH),
                    entry("ck_top_up_state", INVARIANT_BREACH),
                    entry("ck_top_up_wallet_decline", INVARIANT_BREACH),
                    entry("ck_top_up_wallet_decline_reason", INVARIANT_BREACH),
                    entry("ck_top_up_payment_intent", INVARIANT_BREACH),
                    entry("ck_top_up_payment_intent_id", INVARIANT_BREACH),
                    entry("ck_top_up_refund", INVARIANT_BREACH),
                    entry("ck_top_up_refund_id", INVARIANT_BREACH),
                    // Never raised: the insert uses ON CONFLICT DO NOTHING (S-16.11).
                    entry("pk_payment_event", EXPECTED),
                    entry("ck_payment_event_id", INVARIANT_BREACH),
                    entry("ck_payment_event_outcome", INVARIANT_BREACH));

    @Bean
    ConstraintRegistry constraintRegistry() {
        return ConstraintRegistry.of(CATEGORIES);
    }
}
