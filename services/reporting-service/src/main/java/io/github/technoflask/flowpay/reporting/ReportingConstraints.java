package io.github.technoflask.flowpay.reporting;

import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.EXPECTED;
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
                    entry("pk_inbox", EXPECTED));

    @Bean
    ConstraintRegistry constraintRegistry() {
        return ConstraintRegistry.of(CATEGORIES);
    }
}
