package io.github.technoflask.flowpay.wallet.limit.persistence;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Refuses to start on a database migrated with the local Limit Tier numbers ({@code
 * db/local/afterMigrate.sql}) unless this is the {@code local} or {@code e2e} profile (S-25.7).
 * Those numbers are small enough for a test run to reach the Balance Cap; anywhere else they would
 * be the real limits.
 *
 * <p>The mark is {@code limit_tier}'s table comment, which only that script writes.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class LocalLimitsGuard implements InitializingBean {

    static final String MARK = "flowpay:local-limits";

    static final Profiles LOCAL_LIMITS_PROFILES = Profiles.of("local | e2e");

    private final DSLContext dsl;
    private final Environment environment;

    @Override
    public void afterPropertiesSet() {
        check(marked(), environment.acceptsProfiles(LOCAL_LIMITS_PROFILES));
    }

    /**
     * @throws IllegalStateException if the database has local limits and this environment may not
     */
    static void check(boolean marked, boolean allowed) {
        if (!marked) {
            return;
        }
        if (!allowed) {
            throw new IllegalStateException(
                    "limit_tier carries the local Limit Tier numbers ('"
                            + MARK
                            + "'): allowed only in the local and e2e profiles");
        }
        log.warn("Limit Tiers use the local numbers (db/local/afterMigrate.sql), not production's");
    }

    boolean marked() {
        String comment =
                dsl.select(
                                DSL.field(
                                        "obj_description('limit_tier'::regclass, 'pg_class')",
                                        String.class))
                        .fetchOne(0, String.class);
        return MARK.equals(comment);
    }
}
