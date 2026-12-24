package io.github.technoflask.flowpay.gateway.routing;

import io.github.technoflask.flowpay.gateway.GatewayTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

/** Who the gateway turns away from the staff paths. {@link RoutesTest} covers who gets through. */
class StaffPathsTest extends GatewayTest {

    @ParameterizedTest
    @CsvSource({
        "customer, /api/v1/ops/top-ups/42/manual-settlement",
        "customer, /api/v1/ops/fundings/42/cancel",
        "customer, /api/v1/admin/summary",
        // The two staff roles don't overlap, and neither is above the other.
        "admin, /api/v1/ops/top-ups/42/manual-settlement",
        "ops, /api/v1/admin/summary",
        // Refused before the route table is looked at, so a 404 can't tell which paths exist.
        "customer, /api/v1/ops/unknown",
        // The same path with the "o" of "ops" percent-encoded.
        "customer, /api/v1/%6Fps/top-ups/42/manual-settlement",
    })
    void withoutTheRoleItIsA403AndReachesNoService(String role, String path) {
        withRole(role, HttpMethod.POST, path)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("ACCESS_DENIED");

        assertNoServiceWasCalled();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/ops/top-ups/42/manual-settlement", "/api/v1/admin/summary"})
    void withoutATokenItIsA401(String path) {
        anonymous(HttpMethod.POST, path).exchange().expectStatus().isUnauthorized();

        assertNoServiceWasCalled();
    }

    @Test
    void anUnlistedStaffPathIsA404ForStaff() {
        withRole("ops", HttpMethod.POST, "/api/v1/ops/unknown")
                .exchange()
                .expectStatus()
                .isNotFound();

        assertNoServiceWasCalled();
    }
}
