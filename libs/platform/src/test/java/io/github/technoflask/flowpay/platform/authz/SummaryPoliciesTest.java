package io.github.technoflask.flowpay.platform.authz;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.authz.Decision.Exposure;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@link Action#VIEW_SUMMARY} as a decision table (ADR-0010): an {@code admin} gate. */
class SummaryPoliciesTest {

    @ParameterizedTest(name = "roles {0}: {1}")
    @CsvSource({
        "admin,          ALLOW,",
        "customer;admin, ALLOW,",
        "customer,       FORBID, REPORTING_ADMIN_ONLY",
        // ops sits beside admin, not above it: it reads no dashboard.
        "ops,            FORBID, REPORTING_ADMIN_ONLY",
        "'',             FORBID, REPORTING_ADMIN_ONLY",
    })
    void adminOnly(String roles, String outcome, String reason) {
        Set<String> roleSet = roles.isEmpty() ? Set.of() : Set.of(roles.split(";"));
        AuthzContext context =
                new AuthzContext(
                        new Subject(UUID.randomUUID(), roleSet),
                        Action.VIEW_SUMMARY,
                        new SummaryResource(),
                        new Environment(Instant.parse("2026-12-01T10:00:00Z"), null));

        Decision decision = Action.VIEW_SUMMARY.policy().evaluate(context);

        if (outcome.equals("ALLOW")) {
            assertThat(decision).isInstanceOf(Decision.Allow.class);
        } else {
            assertThat(decision).isEqualTo(new Decision.Deny(reason, Exposure.valueOf(outcome)));
        }
    }
}
