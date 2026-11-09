package io.github.technoflask.flowpay.kyc.application.api;

import static io.github.technoflask.flowpay.kyc.jooq.tables.Outbox.OUTBOX;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.kyc.application.usecase.FixedClock;
import io.github.technoflask.flowpay.kyc.jooq.tables.records.OutboxRecord;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.ObjectMapper;

/**
 * The acceptance criteria of #9, end to end: HTTP in, rows and logs out. The API's own cases (every
 * status and code) are in {@link KycApplicationControllerTest}; it already covers a second open
 * application (409) and the same PAN for two Customers (both {@code SUBMITTED}).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(FixedClock.class)
@ExtendWith(OutputCaptureExtension.class)
class SubmitKycApplicationAcceptanceTest {

    private static final String APPLICATIONS = "/v1/kyc/applications";
    private static final String CURRENT = "/v1/kyc/applications/current";

    /**
     * Loggers turned up to DEBUG, so that the logs searched are the most a service would ever
     * write: Spring MVC logs each request body it reads, jOOQ each statement with its bind values.
     */
    private static final List<String> VERBOSE_LOGGERS =
            List.of("io.github.technoflask.flowpay", "org.springframework.web", "org.jooq");

    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @Autowired private MockMvcTester mvc;
    @Autowired private DSLContext dsl;
    @Autowired private ObjectMapper json;
    @Autowired private LoggingSystem logging;

    private UUID customer;

    @BeforeEach
    void setUp() {
        customer = UUID.randomUUID();
        VERBOSE_LOGGERS.forEach(name -> logging.setLogLevel(name, LogLevel.DEBUG));
    }

    @AfterEach
    void restoreLogLevels() {
        VERBOSE_LOGGERS.forEach(name -> logging.setLogLevel(name, null));
    }

    private static String body(String legalName, String dateOfBirth, String pan) {
        return """
               {"legalName": "%s", "dateOfBirth": "%s", "pan": "%s"}
               """
                .formatted(legalName, dateOfBirth, pan);
    }

    private MvcTestResult submit(String json) {
        return mvc.post()
                .uri(APPLICATIONS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(customer))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)
                .exchange();
    }

    private MvcTestResult current() {
        return mvc.get()
                .uri(CURRENT)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(customer))
                .exchange();
    }

    private static String content(MvcTestResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private UUID applicationId(MvcTestResult created) {
        return UUID.fromString(json.readTree(content(created)).get("id").asString());
    }

    @Test
    void aSubmissionIsAnnouncedOnTheOutboxWithIdsOnly() {
        MvcTestResult created = submit(body("Ananya Verma", "1990-04-12", "BKFPS4821Q"));
        assertThat(created).hasStatus(HttpStatus.CREATED);
        UUID applicationId = applicationId(created);

        List<OutboxRecord> events =
                dsl.selectFrom(OUTBOX).where(OUTBOX.AGGREGATE_ID.eq(applicationId)).fetch();
        assertThat(events).hasSize(1);
        OutboxRecord event = events.getFirst();
        assertThat(event.getAggregateType()).isEqualTo("application");
        assertThat(event.getType()).isEqualTo("flowpay.kyc.KycApplicationSubmitted");
        assertThat(event.getEventVersion()).isEqualTo((short) 1);
        // Exactly these two fields: no PII leaves the service.
        assertThat(json.readTree(event.getPayload().data()))
                .isEqualTo(
                        json.valueToTree(
                                Map.of(
                                        "applicationId", applicationId.toString(),
                                        "customerId", customer.toString())));
    }

    /**
     * Every path a Customer's details can take: accepted, refused, read back, and each rule broken.
     * None of the values sent may appear in a response or a log line, in any case.
     */
    @Test
    void identityDetailsReachNeitherResponsesNorLogs(CapturedOutput output) {
        List<MvcTestResult> results = new ArrayList<>();
        results.add(submit(body("Ananya Verma", "1990-04-12", "BKFPS4821Q")));
        results.add(submit(body("Ananya Verma", "1990-04-12", "BKFPS4821Q"))); // 409
        results.add(current());
        results.add(submit(body("Ananya Verma", "1990-04-12", "BKFCS4821Q"))); // company PAN
        results.add(submit(body("Ananya Verma", "1990-02-30", "BKFPS4821Q"))); // no such date
        results.add(submit(body("Ananya Verma", "12/04/1990", "BKFPS4821Q"))); // not ISO
        results.add(submit(body("Ananya Verma", "2015-01-01", "BKFPS4821Q"))); // a minor
        results.add(submit(body("Ananya Verma\\u0007", "1990-04-12", "BKFPS4821Q")));

        assertThat(results)
                .extracting(result -> result.getResponse().getStatus())
                .containsExactly(201, 409, 200, 422, 422, 422, 422, 422);

        // The logs searched are real: the request bodies and the SQL were logged.
        assertThat(output).contains("SubmitKycApplicationRequest[***]");
        assertThat(output.getAll()).containsIgnoringCase("insert into");

        List<String> identityDetails =
                List.of(
                        "Ananya",
                        "Verma",
                        "BKFPS4821Q",
                        "BKFCS4821Q",
                        "1990-04-12",
                        "1990-02-30",
                        "12/04/1990",
                        "2015-01-01");
        for (String detail : identityDetails) {
            assertThat(output.getAll()).as("logs").doesNotContainIgnoringCase(detail);
            for (MvcTestResult result : results) {
                assertThat(content(result)).as("response").doesNotContainIgnoringCase(detail);
            }
        }
    }
}
