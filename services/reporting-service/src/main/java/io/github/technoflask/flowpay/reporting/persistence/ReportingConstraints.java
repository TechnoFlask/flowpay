package io.github.technoflask.flowpay.reporting.persistence;

import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.EXPECTED;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.INVARIANT_BREACH;
import static java.util.Map.entry;

import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * reporting's constraint registry (ADR-0007), as listed in {@code docs/schema.md}: one for the
 * whole service, since the platform takes one, covering every module's tables and the platform's
 * inbox. No client input reaches those tables, only events, so it has no Validation gaps.
 */
@Configuration(proxyBeanMethods = false)
public class ReportingConstraints {

    static final Map<String, ConstraintCategory> CATEGORIES =
            Map.ofEntries(
                    // Never raised: the platform Inbox inserts ON CONFLICT DO NOTHING.
                    entry("pk_inbox", EXPECTED),
                    // Never raised: FlowFactRepository inserts ON CONFLICT DO NOTHING on it.
                    entry("pk_flow_fact", EXPECTED),
                    // FlowFactRepository writes only its own codes, Slot cuts every time to its
                    // bucket, and the payload refuses a zero or negative amount, a currency other
                    // than INR and a third decimal as a poison event; any of them firing is a bug.
                    entry("ck_flow_fact_flow", INVARIANT_BREACH),
                    entry("ck_flow_fact_slot", INVARIANT_BREACH),
                    entry("ck_flow_fact_amount", INVARIANT_BREACH),
                    entry("ck_flow_fact_currency", INVARIANT_BREACH),
                    entry("ck_flow_fact_scale", INVARIANT_BREACH),
                    // Never raised: WalletRepository inserts ON CONFLICT DO NOTHING on it.
                    entry("pk_wallet", EXPECTED),
                    // Never raised: DisputeRepository upserts ON CONFLICT on it, moving forward.
                    entry("pk_dispute", EXPECTED),
                    // The payload refuses a blank id, a non-positive amount, a currency other than
                    // INR and a third decimal, and DisputeStatus writes only its own ranks; any of
                    // them firing is a bug.
                    entry("ck_dispute_id", INVARIANT_BREACH),
                    entry("ck_dispute_status", INVARIANT_BREACH),
                    entry("ck_dispute_amount", INVARIANT_BREACH),
                    entry("ck_dispute_currency", INVARIANT_BREACH),
                    entry("ck_dispute_scale", INVARIANT_BREACH));

    @Bean
    ConstraintRegistry constraintRegistry() {
        return ConstraintRegistry.of(CATEGORIES);
    }
}
