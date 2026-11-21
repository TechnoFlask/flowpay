package io.github.technoflask.flowpay.platform.authz;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.authz.Decision.Exposure;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@link Action#SETTLE_TOP_UP_MANUALLY} as a decision table (ADR-0010). */
class TopUpPoliciesTest {

    @ParameterizedTest(name = "roles {0}: {1}")
    @CsvSource({
        "ops,          ALLOW,",
        "customer;ops, ALLOW,",
        // The Top-up's own Customer may not mark their refund paid either.
        "customer,     FORBID, PAYMENT_OPS_ONLY",
        "'',           FORBID, PAYMENT_OPS_ONLY",
    })
    void settleManually(String roles, String outcome, String reason) {
        Set<String> roleSet = roles.isEmpty() ? Set.of() : Set.of(roles.split(";"));
        AuthzContext context =
                new AuthzContext(
                        new Subject(UUID.randomUUID(), roleSet),
                        Action.SETTLE_TOP_UP_MANUALLY,
                        new TopUpResource(UUID.randomUUID()),
                        new Environment(Instant.parse("2026-11-21T10:00:00Z"), null));

        Decision decision = Action.SETTLE_TOP_UP_MANUALLY.policy().evaluate(context);

        if (outcome.equals("ALLOW")) {
            assertThat(decision).isInstanceOf(Decision.Allow.class);
        } else {
            assertThat(decision).isEqualTo(new Decision.Deny(reason, Exposure.valueOf(outcome)));
        }
    }
}
