package io.github.technoflask.flowpay.notification.persistence;

import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.EXPECTED;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.INVARIANT_BREACH;
import static java.util.Map.entry;

import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * notification's constraint registry (ADR-0007), as listed in {@code docs/schema.md}: one for the
 * whole service, since the platform takes one, covering its table and the platform's inbox. No
 * client input reaches those tables, so it has no Validation gaps.
 */
@Configuration(proxyBeanMethods = false)
public class NotificationConstraints {

    static final Map<String, ConstraintCategory> CATEGORIES =
            Map.ofEntries(
                    // Never raised: the platform Inbox inserts ON CONFLICT DO NOTHING.
                    entry("pk_inbox", EXPECTED),
                    // Never raised: NotificationRepository inserts ON CONFLICT DO NOTHING on it.
                    entry("uq_notification_source_event_recipient", EXPECTED),
                    // The app sets a fresh UUIDv7, and every NotificationType is in the check;
                    // either firing is a bug.
                    entry("pk_notification", INVARIANT_BREACH),
                    entry("ck_notification_type", INVARIANT_BREACH));

    @Bean
    ConstraintRegistry constraintRegistry() {
        return ConstraintRegistry.of(CATEGORIES);
    }
}
