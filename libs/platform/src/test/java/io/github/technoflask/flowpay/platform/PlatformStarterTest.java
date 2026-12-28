package io.github.technoflask.flowpay.platform;

import static io.github.technoflask.flowpay.platform.testapp.PostgresErrors.LEAKED_VALUE;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.technoflask.flowpay.platform.authz.Admin;
import io.github.technoflask.flowpay.platform.authz.Ops;
import io.github.technoflask.flowpay.platform.testapp.TestApplication;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@SpringBootTest(classes = TestApplication.class)
@AutoConfigureMockMvc
@AutoConfigureTracing
@ExtendWith(OutputCaptureExtension.class)
class PlatformStarterTest {

    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void jwt(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @Autowired private MockMvcTester mvc;

    private MvcTestResult get(String path, String token) {
        return mvc.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
    }

    @Nested
    class Authentication {

        @Test
        void requestWithoutTokenGets401AsProblemDetail() {
            MvcTestResult result = mvc.get().uri("/test/me").exchange();

            assertThat(result)
                    .hasStatus(HttpStatus.UNAUTHORIZED)
                    .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(result.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE))
                    .startsWith("Bearer");
            assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(401);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("UNAUTHENTICATED");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.type")
                    .isEqualTo("urn:flowpay:problem:UNAUTHENTICATED");
            assertThat(result).bodyJson().extractingPath("$.traceId").asString().hasSize(32);
        }

        @Test
        void validTokenReachesControllerWithCustomerId() {
            UUID customerId = UUID.randomUUID();

            assertThat(get("/test/me", tokens.token(customerId)))
                    .hasStatusOk()
                    .hasBodyTextEqualTo(customerId.toString());
        }

        @Test
        void tokenSignedByAnotherKeyIsRejected() {
            assertUnauthenticated(
                    get("/test/me", tokens.tokenSignedByAnotherKey(UUID.randomUUID())));
        }

        @Test
        void tokenFromAnotherIssuerIsRejected() {
            String token =
                    tokens.token(
                            UUID.randomUUID(),
                            claims -> claims.issuer("http://elsewhere/realms/flowpay"));

            assertUnauthenticated(get("/test/me", token));
        }

        /** An ID token names the client that logged the user in, not the API. */
        @Test
        void idTokenIsRejected() {
            String token =
                    tokens.token(
                            UUID.randomUUID(),
                            claims -> claims.audience("flowpay-gateway").claim("typ", "ID"));

            assertUnauthenticated(get("/test/me", token));
        }

        @Test
        void accessTokenForAnotherApiIsRejected() {
            String token =
                    tokens.token(
                            UUID.randomUUID(),
                            claims -> claims.audience("another-api").claim("typ", "Bearer"));

            assertUnauthenticated(get("/test/me", token));
        }

        @Test
        void tokenWithoutAnAudienceIsRejected() {
            String token =
                    tokens.token(UUID.randomUUID(), claims -> claims.audience((String) null));

            assertUnauthenticated(get("/test/me", token));
        }

        /** Keycloak adds audiences of its own, such as {@code account}. */
        @Test
        void tokenForSeveralApisIsAcceptedWhenOursIsAmongThem() {
            String token =
                    tokens.token(
                            UUID.randomUUID(),
                            claims -> claims.audience(List.of("account", "flowpay-api")));

            assertThat(get("/test/me", token)).hasStatusOk();
        }

        @Test
        void expiredTokenIsRejected() {
            Instant past = Instant.now().minusSeconds(3600);
            String token =
                    tokens.token(
                            UUID.randomUUID(),
                            claims ->
                                    claims.issueTime(Date.from(past))
                                            .expirationTime(Date.from(past.plusSeconds(300))));

            assertUnauthenticated(get("/test/me", token));
        }

        @Test
        void tokenWhoseSubjectIsNotAUuidIsRejected() {
            assertUnauthenticated(get("/test/me", tokens.tokenWithSubject("service-account-x")));
        }

        @Test
        void tokenWhoseSubjectIsANonCanonicalUuidIsRejected() {
            assertUnauthenticated(get("/test/me", tokens.tokenWithSubject("1-1-1-1-1")));
        }

        @Test
        void healthIsPublic() {
            assertThat(mvc.get().uri("/actuator/health").exchange()).hasStatusOk();
        }

        private void assertUnauthenticated(MvcTestResult result) {
            assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("UNAUTHENTICATED");
        }
    }

    @Nested
    class Authorization {

        @Test
        void concealedDenyIsIndistinguishableFromNotFound() {
            MvcTestResult result = get("/test/concealed", tokens.token(UUID.randomUUID()));

            assertThat(result)
                    .hasStatus(HttpStatus.NOT_FOUND)
                    .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.detail")
                    .isEqualTo(Problems.notFound().getDetail());
        }

        @Test
        void forbiddenDenyGets403WithItsReasonAsCode() {
            MvcTestResult result = get("/test/forbidden", tokens.token(UUID.randomUUID()));

            assertThat(result)
                    .hasStatus(HttpStatus.FORBIDDEN)
                    .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("WALLET_FROZEN");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.type")
                    .isEqualTo("urn:flowpay:problem:WALLET_FROZEN");
            assertThat(result).bodyJson().extractingPath("$.traceId").asString().hasSize(32);
        }
    }

    @Nested
    class OpsGate {

        private static final String UNCHECKED = Ops.PATH_PREFIX + "/test/unchecked";

        @Test
        void customerIsRefusedAtTheEdgeEvenWithoutAPolicyCheck() {
            UUID customerId = UUID.randomUUID();
            Logger audit =
                    (Logger) LoggerFactory.getLogger("io.github.technoflask.flowpay.authz.audit");
            ListAppender<ILoggingEvent> audited = new ListAppender<>();
            audited.start();
            audit.addAppender(audited);

            MvcTestResult result;
            try {
                result = get(UNCHECKED, tokens.token(customerId));
            } finally {
                audit.detachAppender(audited);
            }

            assertThat(result)
                    .hasStatus(HttpStatus.FORBIDDEN)
                    .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("TEST_OPS_ONLY");
            assertThat(audited.list)
                    .singleElement()
                    .satisfies(
                            event ->
                                    assertThat(event.getKeyValuePairs())
                                            .extracting(pair -> pair.key + "=" + pair.value)
                                            .contains(
                                                    "authz.decision=deny",
                                                    "authz.action=OPS_PATH",
                                                    "authz.reason=TEST_OPS_ONLY",
                                                    "authz.customerId=" + customerId));
        }

        @Test
        void opsPassesTheEdge() {
            MvcTestResult result =
                    get(UNCHECKED, tokens.token(UUID.randomUUID(), TestTokens.roles("ops")));

            assertThat(result).hasStatus(HttpStatus.OK);
            assertThat(result).hasBodyTextEqualTo("reached");
        }

        @Test
        void noTokenIsStill401() {
            assertThat(mvc.get().uri(UNCHECKED).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
        }

        /** admin sits beside ops, not above it. */
        @Test
        void adminIsRefusedWithTheOpsCode() {
            MvcTestResult result =
                    get(UNCHECKED, tokens.token(UUID.randomUUID(), TestTokens.roles("admin")));

            assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("TEST_OPS_ONLY");
        }
    }

    /** Every service guards the admin prefix, even one that declared no admin gate. */
    @Nested
    class AdminGate {

        private static final String UNCHECKED = Admin.PATH_PREFIX + "/test/unchecked";

        @Test
        void customerIsRefusedAtTheEdgeWithTheGenericCode() {
            UUID customerId = UUID.randomUUID();
            Logger audit =
                    (Logger) LoggerFactory.getLogger("io.github.technoflask.flowpay.authz.audit");
            ListAppender<ILoggingEvent> audited = new ListAppender<>();
            audited.start();
            audit.addAppender(audited);

            MvcTestResult result;
            try {
                result = get(UNCHECKED, tokens.token(customerId));
            } finally {
                audit.detachAppender(audited);
            }

            assertThat(result)
                    .hasStatus(HttpStatus.FORBIDDEN)
                    .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("ACCESS_DENIED");
            assertThat(audited.list)
                    .singleElement()
                    .satisfies(
                            event ->
                                    assertThat(event.getKeyValuePairs())
                                            .extracting(pair -> pair.key + "=" + pair.value)
                                            .contains(
                                                    "authz.decision=deny",
                                                    "authz.action=ADMIN_PATH",
                                                    "authz.reason=ACCESS_DENIED",
                                                    "authz.customerId=" + customerId));
        }

        @Test
        void opsIsRefused() {
            MvcTestResult result =
                    get(UNCHECKED, tokens.token(UUID.randomUUID(), TestTokens.roles("ops")));

            assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        }

        @Test
        void adminPassesTheEdge() {
            MvcTestResult result =
                    get(UNCHECKED, tokens.token(UUID.randomUUID(), TestTokens.roles("admin")));

            assertThat(result).hasStatus(HttpStatus.OK);
            assertThat(result).hasBodyTextEqualTo("reached");
        }

        @Test
        void noTokenIsStill401() {
            assertThat(mvc.get().uri(UNCHECKED).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
        }
    }

    @Nested
    class Errors {

        @Test
        void invalidBodyGets422WithAPointerPerViolation() {
            MvcTestResult result =
                    mvc.post()
                            .uri("/test/orders")
                            .header(
                                    HttpHeaders.AUTHORIZATION,
                                    "Bearer " + tokens.token(UUID.randomUUID()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(
                                    """
                                    {"reference": " ", "lines": [{"quantity": 1}, {"quantity": 0}]}
                                    """)
                            .exchange();

            assertThat(result)
                    .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                    .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.errors[*].pointer")
                    .asArray()
                    .containsExactlyInAnyOrder("#/reference", "#/lines/1/quantity");
            assertThat(result).bodyJson().extractingPath("$.errors[*].detail").asArray().hasSize(2);
        }

        @Test
        void unexpectedExceptionGets500WithoutItsMessage() {
            MvcTestResult result = get("/test/boom", tokens.token(UUID.randomUUID()));

            assertThat(result)
                    .hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                    .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("INTERNAL_ERROR");
            assertThat(result).bodyJson().extractingPath("$.traceId").asString().hasSize(32);
            assertThat(result)
                    .bodyText()
                    .doesNotContain("SELECT", "IllegalStateException", "at io.github");
        }

        @Test
        void validationGapViolationGets422AndLogsTheMissedRule(CapturedOutput output) {
            MvcTestResult result =
                    get("/test/violations/validation-gap", tokens.token(UUID.randomUUID()));

            assertThat(result)
                    .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                    .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED");
            assertThat(result)
                    .bodyText()
                    .doesNotContain("ck_test_order_reference", "test_order", LEAKED_VALUE);
            assertThat(output)
                    .contains("ERROR")
                    .contains("ck_test_order_reference", "23514", "test_order", "VALIDATION_GAP")
                    .doesNotContain(LEAKED_VALUE);
        }

        @Test
        void unregisteredViolationIsAnInvariantBreach(CapturedOutput output) {
            MvcTestResult result =
                    get("/test/violations/unregistered", tokens.token(UUID.randomUUID()));

            assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("INTERNAL_ERROR");
            assertThat(result).bodyJson().extractingPath("$.traceId").asString().hasSize(32);
            assertThat(result).bodyText().doesNotContain("uq_test_order_unmapped", LEAKED_VALUE);
            assertThat(output)
                    .contains("uq_test_order_unmapped", "23505", "INVARIANT_BREACH")
                    .doesNotContain(LEAKED_VALUE);
        }

        @Test
        void expectedViolationThatReachesTheHandlerIsA500(CapturedOutput output) {
            MvcTestResult result =
                    get("/test/violations/expected-unhandled", tokens.token(UUID.randomUUID()));

            assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(output)
                    .contains("uq_test_order_open", "EXPECTED")
                    .doesNotContain(LEAKED_VALUE);
        }

        @Test
        void otherDatabaseErrorsAreLoggedWithoutTheServerMessage(CapturedOutput output) {
            MvcTestResult result =
                    get("/test/violations/other-database-error", tokens.token(UUID.randomUUID()));

            assertThat(result).hasStatus(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(output)
                    .contains("40001", "DataIntegrityViolationException")
                    .doesNotContain(LEAKED_VALUE, "already exists");
        }

        /** ADR-0006: the transaction rolled back, so the client may simply retry. */
        @Test
        void aLockTimeoutIsA503WithRetryAfter(CapturedOutput output) {
            MvcTestResult result =
                    get("/test/violations/lock-timeout", tokens.token(UUID.randomUUID()));

            assertThat(result)
                    .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
                    .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                    .hasHeader(HttpHeaders.RETRY_AFTER, "1");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.code")
                    .isEqualTo("TEMPORARILY_UNAVAILABLE");
            assertThat(output).contains("Lock timeout", "55P03").doesNotContain(LEAKED_VALUE);
        }

        @Test
        void aDeadlockIsA503AndLoggedAsABug(CapturedOutput output) {
            MvcTestResult result =
                    get("/test/violations/deadlock", tokens.token(UUID.randomUUID()));

            assertThat(result)
                    .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
                    .hasHeader(HttpHeaders.RETRY_AFTER, "1");
            assertThat(output).contains("ERROR", "Deadlock", "40P01").doesNotContain(LEAKED_VALUE);
        }

        @Test
        void springMvcErrorsGetACodeDerivedFromTheirStatus() {
            MvcTestResult result = get("/test/missing", tokens.token(UUID.randomUUID()));

            assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.type")
                    .isEqualTo("urn:flowpay:problem:NOT_FOUND");
        }
    }

    @Test
    void logsAreBridgedToOpenTelemetry() {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();

        assertThat(
                        context.getLogger(Logger.ROOT_LOGGER_NAME)
                                .getAppender(PlatformAutoConfiguration.OPEN_TELEMETRY_APPENDER))
                .isNotNull();
    }
}
