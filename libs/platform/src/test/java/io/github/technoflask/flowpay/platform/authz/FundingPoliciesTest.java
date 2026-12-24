package io.github.technoflask.flowpay.platform.authz;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.authz.Decision.Exposure;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** {@link Action#CANCEL_STALE_FUNDING} as a decision table (ADR-0010): an {@code ops} gate. */
class FundingPoliciesTest {

    @ParameterizedTest(name = "roles {0}: {1}")
    @CsvSource({
        "ops,          ALLOW,",
        "customer;ops, ALLOW,",
        // The Funding's own Customer may not cancel it, nor may admin, who moves nothing.
        "customer,     FORBID, WALLET_OPS_ONLY",
        "admin,        FORBID, WALLET_OPS_ONLY",
        "'',           FORBID, WALLET_OPS_ONLY",
    })
    void opsOnly(String roles, String outcome, String reason) {
        Set<String> roleSet = roles.isEmpty() ? Set.of() : Set.of(roles.split(";"));
        AuthzContext context =
                new AuthzContext(
                        new Subject(UUID.randomUUID(), roleSet),
                        Action.CANCEL_STALE_FUNDING,
                        new FundingResource(UUID.randomUUID()),
                        new Environment(Instant.parse("2026-12-07T10:00:00Z"), null));

        Decision decision = Action.CANCEL_STALE_FUNDING.policy().evaluate(context);

        if (outcome.equals("ALLOW")) {
            assertThat(decision).isInstanceOf(Decision.Allow.class);
        } else {
            assertThat(decision).isEqualTo(new Decision.Deny(reason, Exposure.valueOf(outcome)));
        }
    }
}
