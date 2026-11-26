package io.github.technoflask.flowpay.reporting;

import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.EXPECTED;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.INVARIANT_BREACH;
import static java.util.Map.entry;

import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * reporting's constraint registry (ADR-0007), as listed in {@code docs/schema.md}. No client input
 * reaches its tables, only events, so it has no Validation gaps.
 */
@Configuration(proxyBeanMethods = false)
public class ReportingConstraints {

    static final Map<String, ConstraintCategory> CATEGORIES =
            Map.ofEntries(
                    // Never raised: the platform Inbox inserts ON CONFLICT DO NOTHING.
                    entry("pk_inbox", EXPECTED),
                    // Never raised: FlowFactRepository inserts ON CONFLICT DO NOTHING on them.
                    entry("pk_funding_fact", EXPECTED),
                    entry("pk_transfer_fact", EXPECTED),
                    // Slot cuts every time to its bucket, and the payload refuses a zero or
                    // negative amount as a poison event; either firing is a bug.
                    entry("ck_funding_fact_slot", INVARIANT_BREACH),
                    entry("ck_funding_fact_amount", INVARIANT_BREACH),
                    entry("ck_transfer_fact_slot", INVARIANT_BREACH),
                    entry("ck_transfer_fact_amount", INVARIANT_BREACH));

    @Bean
    ConstraintRegistry constraintRegistry() {
        return ConstraintRegistry.of(CATEGORIES);
    }
}
