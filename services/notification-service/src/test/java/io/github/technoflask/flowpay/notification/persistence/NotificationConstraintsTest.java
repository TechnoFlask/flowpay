package io.github.technoflask.flowpay.notification.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.notification.inbox.ServiceTest;
import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import java.util.Set;
import java.util.stream.Collectors;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** ADR-0007: every constraint in notification's schema has a category on purpose. */
class NotificationConstraintsTest extends ServiceTest {

    @Autowired private ConstraintRegistry registry;
    @Autowired private DSLContext dsl;

    @Test
    void theRegistryIsTheOneTheServiceUses() {
        assertThat(registry.categoryOf("pk_inbox")).isEqualTo(ConstraintCategory.EXPECTED);
    }

    /** A constraint added by a later migration fails here until it is given a category. */
    @Test
    void everyConstraintInTheSchemaIsRegistered() {
        Set<String> inSchema =
                dsl
                        .fetch(
                                """
                                SELECT con.conname AS name
                                  FROM pg_constraint con
                                  JOIN pg_class rel ON rel.oid = con.conrelid
                                  JOIN pg_namespace ns ON ns.oid = rel.relnamespace
                                 WHERE ns.nspname = 'public'
                                   AND con.contype IN ('p', 'u', 'c', 'f', 'x')
                                   AND rel.relname <> 'flyway_schema_history'
                                UNION
                                SELECT idx.relname
                                  FROM pg_index i
                                  JOIN pg_class idx ON idx.oid = i.indexrelid
                                  JOIN pg_namespace ns ON ns.oid = idx.relnamespace
                                 WHERE ns.nspname = 'public'
                                   AND i.indisunique
                                   AND NOT EXISTS (
                                       SELECT 1 FROM pg_constraint c WHERE c.conindid = i.indexrelid)
                                   AND idx.relname NOT LIKE 'flyway_schema_history%'
                                UNION
                                SELECT t.tgname
                                  FROM pg_trigger t
                                  JOIN pg_class rel ON rel.oid = t.tgrelid
                                  JOIN pg_namespace ns ON ns.oid = rel.relnamespace
                                 WHERE ns.nspname = 'public' AND NOT t.tgisinternal
                                """)
                        .getValues("name", String.class)
                        .stream()
                        .collect(Collectors.toSet());

        assertThat(inSchema).contains("pk_inbox");
        assertThat(NotificationConstraints.CATEGORIES.keySet())
                .containsExactlyInAnyOrderElementsOf(inSchema);
    }
}
