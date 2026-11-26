package io.github.technoflask.flowpay.reporting.summary.api;

import static io.github.technoflask.flowpay.reporting.jooq.Tables.DISPUTE;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.FUNDING_FACT;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.TRANSFER_FACT;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.WALLET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.reporting.ServiceTest;
import io.github.technoflask.flowpay.reporting.TestClock;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import io.github.technoflask.flowpay.reporting.summary.api.dto.SummaryResponse;
import io.github.technoflask.flowpay.reporting.summary.api.dto.SummaryResponse.Day;
import io.github.technoflask.flowpay.reporting.summary.api.dto.SummaryResponse.Total;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code GET /v1/admin/summary} (issue #69) over rows put straight into the projections: the
 * listeners filling them are {@code FlowFactListenerTest}'s and {@code StockListenerTest}'s.
 *
 * <p>Other tests share the database. Each test here stops the clock on its own day years from now,
 * which no other test's facts fall on, and gives its disputes a currency only it uses; the Wallet
 * count, which has neither, is checked as a difference.
 */
class SummaryApiTest extends ServiceTest {

    private static final String SUMMARY = "/v1/admin/summary";

    @Autowired private MockMvcTester mvc;
    @Autowired private DSLContext dsl;
    @Autowired private TestClock clock;
    @Autowired private ObjectMapper json;

    @AfterEach
    void runTheClock() {
        clock.run();
    }

    @Test
    void sevenDaysByDefaultOldestFirstAndOnlyTodayPartial() {
        stopAtNoonIst(LocalDate.parse("2031-03-10"));

        List<Day> days = summary("").days();

        assertThat(days)
                .extracting(Day::day)
                .containsExactly(
                        LocalDate.parse("2031-03-04"),
                        LocalDate.parse("2031-03-05"),
                        LocalDate.parse("2031-03-06"),
                        LocalDate.parse("2031-03-07"),
                        LocalDate.parse("2031-03-08"),
                        LocalDate.parse("2031-03-09"),
                        LocalDate.parse("2031-03-10"));
        assertThat(days)
                .filteredOn(Day::partial)
                .extracting(Day::day)
                .containsExactly(LocalDate.parse("2031-03-10"));
    }

    @Test
    void oneDayIsTodayOnly() {
        stopAtNoonIst(LocalDate.parse("2031-04-10"));

        assertThat(summary("?days=1").days())
                .extracting(Day::day, Day::partial)
                .containsExactly(tuple(LocalDate.parse("2031-04-10"), true));
    }

    @Test
    void thirtyOneDaysIsTheMost() {
        stopAtNoonIst(LocalDate.parse("2031-05-31"));

        List<Day> days = summary("?days=31").days();

        assertThat(days).hasSize(31);
        assertThat(days.getFirst().day()).isEqualTo(LocalDate.parse("2031-05-01"));
    }

    /** Acceptance: a day when nothing happened is there, with empty lists, not a zero in INR. */
    @Test
    void aQuietDayIsThereWithEmptyLists() {
        stopAtNoonIst(LocalDate.parse("2031-06-10"));

        Day quiet = summary("?days=3").days().getFirst();

        assertThat(quiet.payIns()).isEmpty();
        assertThat(quiet.transfers()).isEmpty();
        assertThat(quiet.partial()).isFalse();
    }

    @Test
    void factsAreSummedPerIndiaDayAndCurrency() {
        stopAtNoonIst(LocalDate.parse("2031-07-10"));
        // 23:45 IST on the 9th and 00:00 IST on the 10th: the slot's India day, not its UTC one.
        funding("2031-07-09T18:15:00Z", "100.00", "INR");
        funding("2031-07-09T18:15:00Z", "50.50", "INR");
        funding("2031-07-09T18:30:00Z", "20.00", "INR");
        funding("2031-07-09T18:30:00Z", "7.00", "USD");
        transfer("2031-07-10T03:00:00Z", "40.00", "INR");

        List<Day> days = summary("?days=2").days();

        assertThat(days.get(0).payIns()).containsExactly(new Total("INR", "150.50", 2));
        assertThat(days.get(1).payIns())
                .containsExactly(new Total("INR", "20.00", 1), new Total("USD", "7.00", 1));
        assertThat(days.get(0).transfers()).isEmpty();
        assertThat(days.get(1).transfers()).containsExactly(new Total("INR", "40.00", 1));
    }

    @Test
    void factsOutsideTheRangeAreLeftOut() {
        stopAtNoonIst(LocalDate.parse("2031-08-10"));
        funding("2031-08-08T18:15:00Z", "1.00", "INR"); // 23:45 IST on the 8th: the day before
        funding("2031-08-10T18:30:00Z", "2.00", "INR"); // 00:00 IST on the 11th: tomorrow
        funding("2031-08-08T18:30:00Z", "3.00", "INR"); // 00:00 IST on the 9th: the first day

        List<Day> days = summary("?days=2").days();

        assertThat(days.get(0).payIns()).containsExactly(new Total("INR", "3.00", 1));
        assertThat(days.get(1).payIns()).isEmpty();
    }

    @Test
    void disputesAreSummedPerStatusAndCurrency() {
        String currency = "ZDA";
        dispute(DisputeStatus.OPEN, "300.00", currency);
        dispute(DisputeStatus.OPEN, "200.00", currency);
        dispute(DisputeStatus.WON, "10.00", currency);

        SummaryResponse.Disputes disputes = summary("").now().disputes();

        assertThat(inCurrency(disputes.open(), currency))
                .containsExactly(new Total(currency, "500.00", 2));
        assertThat(inCurrency(disputes.won(), currency))
                .containsExactly(new Total(currency, "10.00", 1));
        assertThat(inCurrency(disputes.lost(), currency)).isEmpty();
    }

    @Test
    void walletsAreCounted() {
        long before = summary("").now().wallets();
        dsl.insertInto(WALLET).set(WALLET.EVENT_ID, UUID.randomUUID()).execute();
        dsl.insertInto(WALLET).set(WALLET.EVENT_ID, UUID.randomUUID()).execute();

        assertThat(summary("").now().wallets()).isEqualTo(before + 2);
    }

    /** Acceptance: totals only, never an id. */
    @Test
    void theResponseHoldsNoIds() {
        stopAtNoonIst(LocalDate.parse("2031-09-10"));
        funding("2031-09-10T03:00:00Z", "100.00", "INR");
        dispute(DisputeStatus.OPEN, "100.00", "INR");
        dsl.insertInto(WALLET).set(WALLET.EVENT_ID, UUID.randomUUID()).execute();

        String body =
                new String(
                        get(SUMMARY, admin()).getResponse().getContentAsByteArray(),
                        StandardCharsets.UTF_8);

        assertThat(body).doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}-");
        assertThat(body).doesNotContain("dp_");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "32", "-1"})
    void aDaysOutsideOneToThirtyOneIsAValidationProblem(String days) {
        MvcTestResult result = get(SUMMARY + "?days=" + days, admin());

        assertThat(result)
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"seven", "1.5"})
    void aDaysThatIsNotANumberIsAProblem(String days) {
        MvcTestResult result = get(SUMMARY + "?days=" + days, admin());

        assertThat(result)
                .hasStatus(HttpStatus.BAD_REQUEST)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    /** Spring reads an empty parameter as a missing one, so it is the default. */
    @Test
    void anEmptyDaysIsTheDefault() {
        stopAtNoonIst(LocalDate.parse("2031-10-10"));

        assertThat(summary("?days=").days()).hasSize(7);
    }

    @Test
    void aCustomerIsRefused() {
        MvcTestResult result = get(SUMMARY, tokens.token(UUID.randomUUID()));

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("REPORTING_ADMIN_ONLY");
    }

    private SummaryResponse summary(String query) {
        MvcTestResult result = get(SUMMARY + query, admin());
        assertThat(result).hasStatusOk();
        return json.readValue(result.getResponse().getContentAsByteArray(), SummaryResponse.class);
    }

    private void stopAtNoonIst(LocalDate today) {
        clock.stopAt(today.atTime(6, 30).toInstant(ZoneOffset.UTC));
    }

    private void funding(String slot, String amount, String currency) {
        dsl.insertInto(FUNDING_FACT)
                .set(FUNDING_FACT.EVENT_ID, UUID.randomUUID())
                .set(FUNDING_FACT.SLOT, Instant.parse(slot).atOffset(ZoneOffset.UTC))
                .set(FUNDING_FACT.AMOUNT, new BigDecimal(amount))
                .set(FUNDING_FACT.CURRENCY, currency)
                .execute();
    }

    private void transfer(String slot, String amount, String currency) {
        dsl.insertInto(TRANSFER_FACT)
                .set(TRANSFER_FACT.EVENT_ID, UUID.randomUUID())
                .set(TRANSFER_FACT.SLOT, Instant.parse(slot).atOffset(ZoneOffset.UTC))
                .set(TRANSFER_FACT.AMOUNT, new BigDecimal(amount))
                .set(TRANSFER_FACT.CURRENCY, currency)
                .execute();
    }

    private void dispute(DisputeStatus status, String amount, String currency) {
        dsl.insertInto(DISPUTE)
                .set(DISPUTE.DISPUTE_ID, "dp_" + UUID.randomUUID().toString().replace("-", ""))
                .set(DISPUTE.STATUS, (short) status.getRank())
                .set(DISPUTE.AMOUNT, new BigDecimal(amount))
                .set(DISPUTE.CURRENCY, currency)
                .execute();
    }

    private static List<Total> inCurrency(List<Total> totals, String currency) {
        return totals.stream().filter(total -> total.currency().equals(currency)).toList();
    }

    private MvcTestResult get(String path, String token) {
        return mvc.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
    }

    private static String admin() {
        return tokens.token(UUID.randomUUID(), TestTokens.roles("admin"));
    }
}
