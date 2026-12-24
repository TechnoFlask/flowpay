package io.github.technoflask.flowpay.payment.persistence;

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
 * payment's constraint registry (ADR-0007), as listed in {@code docs/schema.md}: one per service,
 * for every feature's tables. The Validation gaps are the CHECKs on what arrives from outside (a
 * client's key and amount, Stripe's dispute), which Java validates first. Breaches are listed
 * although they are the default, so each has been given a category on purpose.
 */
@Configuration(proxyBeanMethods = false)
class PaymentConstraints {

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
                    // V11: the operator's request is validated for the reference first.
                    entry("ck_top_up_settlement", INVARIANT_BREACH),
                    entry("ck_top_up_settlement_reference", VALIDATION_GAP),
                    // Never raised: the insert uses ON CONFLICT DO NOTHING (S-16.11).
                    entry("pk_payment_event", EXPECTED),
                    entry("ck_payment_event_id", INVARIANT_BREACH),
                    entry("ck_payment_event_outcome", INVARIANT_BREACH),
                    entry("pk_top_up_trace", EXPECTED),
                    entry("fk_top_up_trace_top_up", INVARIANT_BREACH),
                    entry("ck_top_up_trace_traceparent", INVARIANT_BREACH),
                    // M3 (V6): disputes. Stripe's values are checked by the Dispute first.
                    entry("ck_dispute_id", VALIDATION_GAP),
                    entry("ck_dispute_reason", VALIDATION_GAP),
                    entry("ck_dispute_amount", VALIDATION_GAP),
                    entry("ck_dispute_currency", VALIDATION_GAP),
                    // Never raised: the insert uses ON CONFLICT DO NOTHING.
                    entry("pk_dispute", EXPECTED),
                    entry("fk_dispute_top_up", INVARIANT_BREACH),
                    entry("ck_dispute_shortfall", INVARIANT_BREACH),
                    entry("ck_dispute_status", INVARIANT_BREACH),
                    entry("ck_dispute_closed", INVARIANT_BREACH),
                    entry("ck_dispute_inquiry_shortfall", INVARIANT_BREACH),
                    entry("uq_top_up_id_payment_intent_currency", INVARIANT_BREACH),
                    // M3 (V8): the reconciliation. Never raised: inserted ON CONFLICT DO
                    // NOTHING, the finding ON CONFLICT DO UPDATE (S-24.6).
                    entry("pk_reconciliation_run", EXPECTED),
                    entry("pk_reconciliation_fee", EXPECTED),
                    entry("pk_reconciliation_finding", EXPECTED),
                    entry("ck_reconciliation_run_look", INVARIANT_BREACH),
                    entry("ck_reconciliation_run_finished", INVARIANT_BREACH),
                    entry("ck_reconciliation_run_counts", INVARIANT_BREACH),
                    entry("fk_reconciliation_fee_run", INVARIANT_BREACH),
                    entry("ck_reconciliation_fee_currency", INVARIANT_BREACH),
                    entry("fk_reconciliation_finding_run", INVARIANT_BREACH),
                    entry("ck_reconciliation_finding_reference", INVARIANT_BREACH),
                    entry("ck_reconciliation_finding_kind", INVARIANT_BREACH),
                    entry("ck_reconciliation_finding_status", INVARIANT_BREACH),
                    entry("ck_reconciliation_finding_cleared", INVARIANT_BREACH),
                    entry("ck_reconciliation_finding_resolved", INVARIANT_BREACH),
                    // The platform Outbox writes these; a breach is a bug in it.
                    entry("pk_outbox", INVARIANT_BREACH),
                    entry("ck_outbox_event_version", INVARIANT_BREACH),
                    entry("ck_outbox_spec_version", INVARIANT_BREACH));

    @Bean
    ConstraintRegistry constraintRegistry() {
        return ConstraintRegistry.of(CATEGORIES);
    }
}
