package io.github.technoflask.flowpay.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.authz.Admin;
import io.github.technoflask.flowpay.platform.authz.Ops;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The admin edge gate in reporting-service (issue #66), on stand-in endpoints: the real summary
 * comes with its metrics. Only {@code admin} gets through {@value Admin#PATH_PREFIX}, answered with
 * reporting's code; {@code admin} has no way into {@value Ops#PATH_PREFIX}.
 */
@Import(AdminGateTest.StandIn.class)
class AdminGateTest extends ServiceTest {

    private static final String ADMIN_PATH = Admin.PATH_PREFIX + "/test/stand-in";
    private static final String OPS_PATH = Ops.PATH_PREFIX + "/test/stand-in";

    @Autowired private MockMvcTester mvc;

    @Test
    void anAdminGetsThrough() {
        MvcTestResult result = get(ADMIN_PATH, token("admin"));

        assertThat(result).hasStatusOk();
        assertThat(result).hasBodyTextEqualTo("reached");
    }

    @Test
    void aCustomerIsRefusedWithReportingsCode() {
        MvcTestResult result = get(ADMIN_PATH, tokens.token(UUID.randomUUID()));

        assertThat(result)
                .hasStatus(HttpStatus.FORBIDDEN)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("REPORTING_ADMIN_ONLY");
    }

    @Test
    void opsIsRefused() {
        MvcTestResult result = get(ADMIN_PATH, token("ops"));

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("REPORTING_ADMIN_ONLY");
    }

    @Test
    void noTokenIs401() {
        assertThat(mvc.get().uri(ADMIN_PATH).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    /** Every service gates the ops prefix, including one with no ops endpoints. */
    @Test
    void anAdminIsRefusedOnTheOpsPrefix() {
        MvcTestResult result = get(OPS_PATH, token("admin"));

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("ACCESS_DENIED");
    }

    private MvcTestResult get(String path, String token) {
        return mvc.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
    }

    private static String token(String role) {
        return tokens.token(UUID.randomUUID(), TestTokens.roles(role));
    }

    /** Endpoints whose use cases check nothing: only the edge guards them. */
    @TestConfiguration(proxyBeanMethods = false)
    static class StandIn {

        @RestController
        static class StandInController {

            @GetMapping(ADMIN_PATH)
            String admin() {
                return "reached";
            }

            @GetMapping(OPS_PATH)
            String ops() {
                return "reached";
            }
        }
    }
}
