package io.github.technoflask.flowpay.kyc.application.persistence;

import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.EXPECTED;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.INVARIANT_BREACH;
import static java.util.Map.entry;

import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * kyc's constraint registry (ADR-0007), as listed in {@code docs/schema.md}. No constraint is a
 * Validation gap: no client input reaches the database in a form it can check.
 *
 * <p>Breaches are listed although they are the default, so a test can check that every constraint
 * in the schema has been given a category on purpose.
 */
@Configuration(proxyBeanMethods = false)
public class KycConstraints {

    static final Map<String, ConstraintCategory> CATEGORIES =
            Map.ofEntries(
                    // Never raised: the insert uses ON CONFLICT DO NOTHING on it.
                    entry("uq_kyc_application_open_customer", EXPECTED),
                    // #10: only a race past the check-first query raises it. The event is retried,
                    // and the retry's check rejects the application as DUPLICATE_PAN.
                    entry("uq_kyc_application_verified_pan", EXPECTED),
                    // Never raised: the platform Inbox uses ON CONFLICT DO NOTHING on it.
                    entry("pk_inbox", EXPECTED),
                    entry("pk_kyc_application", INVARIANT_BREACH),
                    entry("pk_kyc_evidence", INVARIANT_BREACH),
                    entry("pk_outbox", INVARIANT_BREACH),
                    entry("ck_kyc_application_status", INVARIANT_BREACH),
                    entry("ck_kyc_application_rejection_reason_code", INVARIANT_BREACH),
                    entry("ck_kyc_application_rejection_reason", INVARIANT_BREACH),
                    entry("ck_kyc_application_decided_at", INVARIANT_BREACH),
                    entry("ck_outbox_event_version", INVARIANT_BREACH),
                    entry("ck_outbox_spec_version", INVARIANT_BREACH),
                    entry("fk_kyc_evidence_application", INVARIANT_BREACH),
                    entry("trg_kyc_application_terminal", INVARIANT_BREACH));

    @Bean
    ConstraintRegistry constraintRegistry() {
        return ConstraintRegistry.of(CATEGORIES);
    }
}
