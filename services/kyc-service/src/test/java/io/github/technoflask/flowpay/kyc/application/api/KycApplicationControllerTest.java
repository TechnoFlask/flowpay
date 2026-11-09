package io.github.technoflask.flowpay.kyc.application.api;

import static io.github.technoflask.flowpay.kyc.application.usecase.FixedClock.NOW_MICROS;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.persistence.KycRows;
import io.github.technoflask.flowpay.kyc.application.usecase.FixedClock;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@SpringBootTest
@AutoConfigureMockMvc
@Import(FixedClock.class)
class KycApplicationControllerTest {

    private static final String APPLICATIONS = "/v1/kyc/applications";
    private static final String CURRENT = "/v1/kyc/applications/current";
    private static final String PAN = "ABCPE1234F";
    private static final String NAME = "Ananya Verma";

    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @Autowired private MockMvcTester mvc;
    @Autowired private DSLContext dsl;

    private UUID customer;
    private KycRows rows;

    @BeforeEach
    void newCustomer() {
        customer = UUID.randomUUID();
        rows = new KycRows(dsl);
    }

    private static String body(String legalName, String dateOfBirth, String pan) {
        return """
               {"legalName": %s, "dateOfBirth": %s, "pan": %s}
               """
                .formatted(quoted(legalName), quoted(dateOfBirth), quoted(pan));
    }

    private static String quoted(String value) {
        return value == null ? "null" : '"' + value + '"';
    }

    private MvcTestResult submit(UUID customerId, String json) {
        return mvc.post()
                .uri(APPLICATIONS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(customerId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)
                .exchange();
    }

    private MvcTestResult submit(String json) {
        return submit(customer, json);
    }

    private MvcTestResult submitValid() {
        return submit(body(NAME, "1990-04-12", PAN));
    }

    private MvcTestResult current(UUID customerId) {
        return mvc.get()
                .uri(CURRENT)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(customerId))
                .exchange();
    }

    private static void assertProblem(MvcTestResult result, HttpStatus status, String code) {
        assertThat(result)
                .hasStatus(status)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo(code);
    }

    private static void assertInvalidField(MvcTestResult result, String pointer) {
        assertProblem(result, HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED");
        assertThat(result).bodyJson().extractingPath("$.errors.length()").isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.errors[0].pointer").isEqualTo(pointer);
    }

    private static String content(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    /** Neither the values sent nor their normalised forms ever come back. */
    private static void assertNoIdentityDetails(MvcTestResult result) {
        assertThat(content(result)).doesNotContain(PAN, "1234F", "Ananya", "Verma", "1990-04-12");
    }

    @Nested
    class Submit {

        @Test
        void acceptsTheApplicationAsSubmitted() {
            MvcTestResult result = submit(body("  Ananya   Verma ", "1990-04-12", " abcpe1234f "));

            assertThat(result)
                    .hasStatus(HttpStatus.CREATED)
                    .hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
            assertThat(result).bodyJson().extractingPath("$.id").asString().hasSize(36);
            assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("SUBMITTED");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.submittedAt")
                    .isEqualTo(NOW_MICROS.toString());
            assertThat(result).bodyJson().extractingPath("$.reviewRequired").isEqualTo(false);
            assertThat(result).bodyJson().doesNotHavePath("$.decidedAt");
            assertThat(result).bodyJson().doesNotHavePath("$.rejection");
            assertThat(result).bodyJson().doesNotHavePath("$.canResubmitAt");
            assertNoIdentityDetails(result);
        }

        @Test
        void theSamePanForTwoCustomersGetsTheSameAnswer() {
            MvcTestResult first = submitValid();
            MvcTestResult second = submit(UUID.randomUUID(), body(NAME, "1990-04-12", PAN));

            assertThat(first).hasStatus(HttpStatus.CREATED);
            assertThat(second).hasStatus(HttpStatus.CREATED);
            assertThat(second).bodyJson().extractingPath("$.status").isEqualTo("SUBMITTED");
        }

        @Test
        void requiresAToken() {
            MvcTestResult result =
                    mvc.post()
                            .uri(APPLICATIONS)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body(NAME, "1990-04-12", PAN))
                            .exchange();

            assertProblem(result, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        }

        @Test
        void missingAndBlankFieldsAreEachReported() {
            MvcTestResult result = submit(body("  ", null, ""));

            assertProblem(result, HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.errors[*].pointer")
                    .asArray()
                    .containsExactlyInAnyOrder("#/legalName", "#/dateOfBirth", "#/pan");
        }

        @Test
        void aPanOfACompanyIsRefusedWithoutEchoingIt() {
            MvcTestResult result = submit(body(NAME, "1990-04-12", "ABCCE1234F"));

            assertInvalidField(result, "#/pan");
            assertThat(content(result)).doesNotContain("ABCCE1234F");
        }

        @Test
        void aDateThatDoesNotExistIsAFieldError() {
            assertInvalidField(submit(body(NAME, "1990-02-30", PAN)), "#/dateOfBirth");
        }

        @Test
        void aDateInAnotherFormatIsAFieldError() {
            assertInvalidField(submit(body(NAME, "12/04/1990", PAN)), "#/dateOfBirth");
        }

        @Test
        void aMinorIsAFieldError() {
            assertInvalidField(submit(body(NAME, "2015-01-01", PAN)), "#/dateOfBirth");
        }

        @Test
        void aNameWithAControlCharacterIsAFieldError() {
            assertInvalidField(submit(body(NAME + "\\u0007", "1990-04-12", PAN)), "#/legalName");
        }

        @Test
        void aSecondOpenApplicationIsRefused() {
            submitValid();

            assertProblem(submitValid(), HttpStatus.CONFLICT, "KYC_APPLICATION_OPEN");
        }

        @Test
        void aVerifiedCustomerIsRefused() {
            rows.verified(customer, NOW_MICROS.minus(Duration.ofDays(2)), NOW_MICROS);

            assertProblem(submitValid(), HttpStatus.CONFLICT, "KYC_ALREADY_VERIFIED");
        }

        @Test
        void aCustomerWhoNeedsAReviewIsRefused() {
            rejectFiveTimes();

            assertProblem(submitValid(), HttpStatus.CONFLICT, "KYC_REVIEW_REQUIRED");
        }

        @Test
        void aCustomerInCooldownIsToldWhenToRetry() {
            // The first Cooldown is 1h; the clock is a fraction of a microsecond past NOW_MICROS.
            Instant decidedAt = NOW_MICROS.minus(Duration.ofMinutes(30));
            rows.rejected(
                    customer,
                    decidedAt.minusSeconds(60),
                    decidedAt,
                    RejectionReason.IDENTITY_MISMATCH);

            MvcTestResult result = submitValid();

            assertProblem(result, HttpStatus.TOO_MANY_REQUESTS, "KYC_COOLDOWN");
            // Rounded up, so a client that waits exactly this long is not refused again.
            assertThat(result.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isEqualTo("1800");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.canResubmitAt")
                    .isEqualTo(NOW_MICROS.plus(Duration.ofMinutes(30)).toString());
        }
    }

    @Nested
    class Current {

        @Test
        void isNotFoundBeforeTheFirstSubmission() {
            assertProblem(current(customer), HttpStatus.NOT_FOUND, "NOT_FOUND");
        }

        @Test
        void requiresAToken() {
            assertProblem(
                    mvc.get().uri(CURRENT).exchange(), HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
        }

        @Test
        void isTheSubmittedApplication() {
            String id = content(submitValid());

            MvcTestResult result = current(customer);

            assertThat(result).hasStatusOk();
            assertThat(result).bodyJson().isEqualTo(id);
            assertNoIdentityDetails(result);
        }

        @Test
        void neverShowsAnotherCustomersApplication() {
            submitValid();

            assertProblem(current(UUID.randomUUID()), HttpStatus.NOT_FOUND, "NOT_FOUND");
        }

        @Test
        void aVisibleRejectionCarriesItsCodeAndMessage() {
            Instant decidedAt = NOW_MICROS.minus(Duration.ofMinutes(10));
            UUID id =
                    rows.rejected(
                            customer,
                            decidedAt.minusSeconds(60),
                            decidedAt,
                            RejectionReason.PAN_INOPERATIVE);

            MvcTestResult result = current(customer);

            assertThat(result).hasStatusOk();
            assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(id.toString());
            assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("REJECTED");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.decidedAt")
                    .isEqualTo(decidedAt.toString());
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.rejection.code")
                    .isEqualTo("PAN_INOPERATIVE");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.rejection.message")
                    .isEqualTo("Link your PAN to Aadhaar, then submit again.");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.canResubmitAt")
                    .isEqualTo(decidedAt.plus(Duration.ofHours(1)).toString());
            assertThat(result).bodyJson().extractingPath("$.reviewRequired").isEqualTo(false);
        }

        @Test
        void aHiddenRejectionGetsOnlyAGenericMessage() {
            rows.rejected(
                    customer,
                    NOW_MICROS.minus(Duration.ofDays(30)),
                    NOW_MICROS.minus(Duration.ofDays(29)),
                    RejectionReason.DUPLICATE_PAN);

            MvcTestResult result = current(customer);

            assertThat(result).hasStatusOk();
            assertThat(result).bodyJson().doesNotHavePath("$.rejection.code");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.rejection.message")
                    .isEqualTo("We couldn't verify your identity.");
            assertThat(content(result)).doesNotContain("DUPLICATE");
            // The Cooldown is long over.
            assertThat(result).bodyJson().doesNotHavePath("$.canResubmitAt");
        }

        @Test
        void flagsACustomerWhoNeedsAReview() {
            rejectFiveTimes();

            MvcTestResult result = current(customer);

            assertThat(result).bodyJson().extractingPath("$.reviewRequired").isEqualTo(true);
            assertThat(result).bodyJson().doesNotHavePath("$.canResubmitAt");
        }
    }

    private void rejectFiveTimes() {
        for (int i = 5; i >= 1; i--) {
            Instant decidedAt = NOW_MICROS.minus(Duration.ofDays(10L * i));
            rows.rejected(
                    customer,
                    decidedAt.minusSeconds(60),
                    decidedAt,
                    RejectionReason.IDENTITY_MISMATCH);
        }
    }
}
