package io.github.technoflask.flowpay.platform.authz;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.authz.Decision.Exposure;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The staff roles' own gate (ADR-0010): each role passes only its own, and none inherits. */
class StaffRoleTest {

    @ParameterizedTest(name = "{0} with roles {1}: {2}")
    @CsvSource({
        "ADMIN, admin,          ALLOW",
        "ADMIN, admin;customer, ALLOW",
        "ADMIN, ops,            FORBID",
        "ADMIN, customer,       FORBID",
        "ADMIN, '',             FORBID",
        "OPS,   ops,            ALLOW",
        "OPS,   admin,          FORBID",
    })
    void onlyItsOwnRolePasses(StaffRole role, String roles, String outcome) {
        Set<String> roleSet = roles.isEmpty() ? Set.of() : Set.of(roles.split(";"));
        AuthzContext context =
                new AuthzContext(
                        new Subject(UUID.randomUUID(), roleSet),
                        Action.DECIDE_DISPUTE_MONEY_STEP,
                        new DisputeResource("du_test"),
                        new Environment(Instant.parse("2026-11-26T10:00:00Z"), null));

        Decision decision = role.only(context, "TEST_STAFF_ONLY");

        if (outcome.equals("ALLOW")) {
            assertThat(decision).isInstanceOf(Decision.Allow.class);
        } else {
            assertThat(decision).isEqualTo(new Decision.Deny("TEST_STAFF_ONLY", Exposure.FORBID));
        }
    }

    @Test
    void eachRoleHasItsOwnPrefixAndAuditName() {
        assertThat(StaffRole.ADMIN.role()).isEqualTo("admin");
        assertThat(StaffRole.ADMIN.pathPrefix()).isEqualTo("/v1/admin");
        assertThat(StaffRole.ADMIN.pathAction()).isEqualTo("ADMIN_PATH");
        assertThat(StaffRole.OPS.pathAction()).isEqualTo("OPS_PATH");
    }
}
