package io.github.technoflask.flowpay.platform.authz;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.authz.Decision.Exposure;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@link Action#DECIDE_DISPUTE_MONEY_STEP} as a decision table (ADR-0010): an {@code ops} gate. */
class DisputePoliciesTest {

    @ParameterizedTest(name = "roles {0}: {1}")
    @CsvSource({
        "ops,          ALLOW,",
        "customer;ops, ALLOW,",
        "customer,     FORBID, PAYMENT_OPS_ONLY",
        // admin sits beside ops, not above it: it takes no money action.
        "admin,        FORBID, PAYMENT_OPS_ONLY",
        "'',           FORBID, PAYMENT_OPS_ONLY",
    })
    void opsOnly(String roles, String outcome, String reason) {
        Set<String> roleSet = roles.isEmpty() ? Set.of() : Set.of(roles.split(";"));
        AuthzContext context =
                new AuthzContext(
                        new Subject(UUID.randomUUID(), roleSet),
                        Action.DECIDE_DISPUTE_MONEY_STEP,
                        new DisputeResource("du_test"),
                        new Environment(Instant.parse("2026-11-23T10:00:00Z"), null));

        Decision decision = Action.DECIDE_DISPUTE_MONEY_STEP.policy().evaluate(context);

        if (outcome.equals("ALLOW")) {
            assertThat(decision).isInstanceOf(Decision.Allow.class);
        } else {
            assertThat(decision).isEqualTo(new Decision.Deny(reason, Exposure.valueOf(outcome)));
        }
    }
}
