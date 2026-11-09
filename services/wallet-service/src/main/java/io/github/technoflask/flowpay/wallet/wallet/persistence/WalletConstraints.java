package io.github.technoflask.flowpay.wallet.wallet.persistence;

import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.EXPECTED;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.INVARIANT_BREACH;
import static java.util.Map.entry;

import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * wallet's constraint registry (ADR-0007), as listed in {@code docs/schema.md}. No constraint is a
 * Validation gap: in M1 no client input reaches these tables.
 *
 * <p>Breaches are listed although they are the default, so a test can check that every constraint
 * in the schema has been given a category on purpose.
 */
@Configuration(proxyBeanMethods = false)
public class WalletConstraints {

    static final Map<String, ConstraintCategory> CATEGORIES =
            Map.ofEntries(
                    // Never raised: the inserts use ON CONFLICT (customer_id) / (handle) on them.
                    entry("uq_wallet_customer", EXPECTED),
                    entry("pk_handle", EXPECTED),
                    // Never raised: the platform Inbox uses ON CONFLICT DO NOTHING on it.
                    entry("pk_inbox", EXPECTED),
                    entry("pk_wallet", INVARIANT_BREACH),
                    entry("pk_outbox", INVARIANT_BREACH),
                    entry("ck_handle_format", INVARIANT_BREACH),
                    entry("ck_outbox_event_version", INVARIANT_BREACH),
                    entry("ck_outbox_spec_version", INVARIANT_BREACH),
                    entry("fk_handle_wallet", INVARIANT_BREACH),
                    entry("uq_handle_current_wallet", INVARIANT_BREACH));

    @Bean
    ConstraintRegistry constraintRegistry() {
        return ConstraintRegistry.of(CATEGORIES);
    }
}
