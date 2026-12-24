package io.github.technoflask.flowpay.platform.authz;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.authz.Decision.Exposure;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The Top-up's operator actions as a decision table (ADR-0010): all are the same {@code ops} gate.
 */
class TopUpPoliciesTest {

    @ParameterizedTest(name = "{0}, roles {1}: {2}")
    @CsvSource({
        "SETTLE_TOP_UP_MANUALLY, ops,          ALLOW,",
        "SETTLE_TOP_UP_MANUALLY, customer;ops, ALLOW,",
        // The Top-up's own Customer may not mark their refund paid either.
        "SETTLE_TOP_UP_MANUALLY, customer,     FORBID, PAYMENT_OPS_ONLY",
        "SETTLE_TOP_UP_MANUALLY, '',           FORBID, PAYMENT_OPS_ONLY",
        "RETRY_TOP_UP_REFUND,    ops,          ALLOW,",
        "RETRY_TOP_UP_REFUND,    customer,     FORBID, PAYMENT_OPS_ONLY",
        "RETRY_TOP_UP_REFUND,    '',           FORBID, PAYMENT_OPS_ONLY",
        "RECOVER_TOP_UP,         ops,          ALLOW,",
        "RECOVER_TOP_UP,         customer,     FORBID, PAYMENT_OPS_ONLY",
        "RECOVER_TOP_UP,         '',           FORBID, PAYMENT_OPS_ONLY",
    })
    void opsOnly(Action action, String roles, String outcome, String reason) {
        Set<String> roleSet = roles.isEmpty() ? Set.of() : Set.of(roles.split(";"));
        AuthzContext context =
                new AuthzContext(
                        new Subject(UUID.randomUUID(), roleSet),
                        action,
                        new TopUpResource(UUID.randomUUID()),
                        new Environment(Instant.parse("2026-11-21T10:00:00Z"), null));

        Decision decision = action.policy().evaluate(context);

        if (outcome.equals("ALLOW")) {
            assertThat(decision).isInstanceOf(Decision.Allow.class);
        } else {
            assertThat(decision).isEqualTo(new Decision.Deny(reason, Exposure.valueOf(outcome)));
        }
    }
}
