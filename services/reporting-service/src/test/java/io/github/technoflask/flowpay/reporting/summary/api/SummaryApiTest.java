package io.github.technoflask.flowpay.reporting.summary.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.reporting.ServiceTest;
import io.github.technoflask.flowpay.reporting.TestClock;
import io.github.technoflask.flowpay.reporting.flow.domain.Flow;
import io.github.technoflask.flowpay.reporting.flow.domain.FlowFact;
import io.github.technoflask.flowpay.reporting.flow.domain.Slot;
import io.github.technoflask.flowpay.reporting.flow.persistence.FlowFactRepository;
import io.github.technoflask.flowpay.reporting.stock.domain.Dispute;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import io.github.technoflask.flowpay.reporting.stock.persistence.DisputeRepository;
import io.github.technoflask.flowpay.reporting.stock.persistence.WalletRepository;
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
 * {@code GET /v1/admin/summary} (issue #69) over rows put straight into the projections by their
 * repositories: each listener filling them has its own test.
 *
 * <p>Other tests share the database. Each test here stops the clock on its own day years from now,
 * which no other test's facts fall on. The dispute totals and the Wallet count are on no day, and
 * every amount is in INR, so they are checked as differences.
 */
class SummaryApiTest extends ServiceTest {

    private static final String SUMMARY = "/v1/admin/summary";

    @Autowired private MockMvcTester mvc;
    @Autowired private FlowFactRepository facts;
    @Autowired private DisputeRepository disputes;
    @Autowired private WalletRepository wallets;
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

    /**
     * Just after India's midnight, the UTC date is still yesterday's: today is India's date, and a
     * fact from its first minutes is on it.
     */
    @Test
    void todayIsIndiasDateBetweenItsMidnightAndUtcs() {
        clock.stopAt(Instant.parse("2031-11-09T18:35:00Z")); // 00:05 IST on the 10th
        funding("2031-11-09T18:30:00Z", "5.00"); // 00:00 IST on the 10th

        List<Day> days = summary("?days=2").days();

        assertThat(days)
                .extracting(Day::day, Day::partial)
                .containsExactly(
                        tuple(LocalDate.parse("2031-11-09"), false),
                        tuple(LocalDate.parse("2031-11-10"), true));
        assertThat(days.get(1).payIns()).containsExactly(new Total("INR", "5.00", 1));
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
    void factsAreSummedPerIndiaDay() {
        stopAtNoonIst(LocalDate.parse("2031-07-10"));
        // 23:45 IST on the 9th and 00:00 IST on the 10th: the slot's India day, not its UTC one.
        funding("2031-07-09T18:15:00Z", "100.00");
        funding("2031-07-09T18:15:00Z", "50.50");
        funding("2031-07-09T18:30:00Z", "20.00");
        transfer("2031-07-10T03:00:00Z", "40.00");

        List<Day> days = summary("?days=2").days();

        assertThat(days.get(0).payIns()).containsExactly(new Total("INR", "150.50", 2));
        assertThat(days.get(1).payIns()).containsExactly(new Total("INR", "20.00", 1));
        assertThat(days.get(0).transfers()).isEmpty();
        assertThat(days.get(1).transfers()).containsExactly(new Total("INR", "40.00", 1));
    }

    @Test
    void factsOutsideTheRangeAreLeftOut() {
        stopAtNoonIst(LocalDate.parse("2031-08-10"));
        funding("2031-08-08T18:15:00Z", "1.00"); // 23:45 IST on the 8th: the day before
        funding("2031-08-10T18:30:00Z", "2.00"); // 00:00 IST on the 11th: tomorrow
        funding("2031-08-08T18:30:00Z", "3.00"); // 00:00 IST on the 9th: the first day

        List<Day> days = summary("?days=2").days();

        assertThat(days.get(0).payIns()).containsExactly(new Total("INR", "3.00", 1));
        assertThat(days.get(1).payIns()).isEmpty();
    }

    @Test
    void disputesAreSummedPerStatus() {
        SummaryResponse.Disputes before = summary("").now().disputes();
        dispute(DisputeStatus.OPEN, "300.00");
        dispute(DisputeStatus.OPEN, "200.00");
        dispute(DisputeStatus.WON, "10.00");

        SummaryResponse.Disputes after = summary("").now().disputes();

        assertThat(grown(before.open(), after.open())).isEqualTo(new Growth("500.00", 2));
        assertThat(grown(before.won(), after.won())).isEqualTo(new Growth("10.00", 1));
        assertThat(grown(before.lost(), after.lost())).isEqualTo(new Growth("0.00", 0));
    }

    @Test
    void walletsAreCounted() {
        long before = summary("").now().wallets();
        wallets.insert(UUID.randomUUID(), LocalDate.EPOCH);
        wallets.insert(UUID.randomUUID(), LocalDate.EPOCH);

        assertThat(summary("").now().wallets()).isEqualTo(before + 2);
    }

    /** From the first of the India month, however few days are asked for. */
    @Test
    void walletsOpenedThisMonthAreCountedApart() {
        stopAtNoonIst(LocalDate.parse("2031-12-20"));
        SummaryResponse.Now before = summary("?days=1").now();
        wallets.insert(UUID.randomUUID(), LocalDate.parse("2031-11-30"));
        wallets.insert(UUID.randomUUID(), LocalDate.parse("2031-12-01"));
        wallets.insert(UUID.randomUUID(), LocalDate.parse("2031-12-20"));

        SummaryResponse.Now after = summary("?days=1").now();
        assertThat(after.wallets()).isEqualTo(before.wallets() + 3);
        assertThat(after.walletsThisMonth()).isEqualTo(before.walletsThisMonth() + 2);
    }

    /** Acceptance: totals only, never an id. */
    @Test
    void theResponseHoldsNoIds() {
        stopAtNoonIst(LocalDate.parse("2031-09-10"));
        funding("2031-09-10T03:00:00Z", "100.00");
        dispute(DisputeStatus.OPEN, "100.00");
        wallets.insert(UUID.randomUUID(), LocalDate.EPOCH);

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

    private void funding(String slot, String amount) {
        fact(Flow.FUNDING, slot, amount);
    }

    private void transfer(String slot, String amount) {
        fact(Flow.TRANSFER, slot, amount);
    }

    private void fact(Flow flow, String slot, String amount) {
        facts.insert(
                new FlowFact(
                        UUID.randomUUID(),
                        flow,
                        new Slot(Instant.parse(slot)),
                        new BigDecimal(amount),
                        "INR"));
    }

    private void dispute(DisputeStatus status, String amount) {
        disputes.moveForward(
                new Dispute(
                        "dp_" + UUID.randomUUID().toString().replace("-", ""),
                        status,
                        new BigDecimal(amount),
                        "INR"));
    }

    /** How much an INR total grew between two reads, as a plain two-decimal sum and a count. */
    private record Growth(String sum, long count) {}

    private static Growth grown(List<Total> before, List<Total> after) {
        Total earlier = inr(before);
        Total later = inr(after);
        return new Growth(
                new BigDecimal(later.sum()).subtract(new BigDecimal(earlier.sum())).toPlainString(),
                later.count() - earlier.count());
    }

    private static Total inr(List<Total> totals) {
        return totals.stream()
                .filter(total -> total.currency().equals("INR"))
                .findFirst()
                .orElse(new Total("INR", "0.00", 0));
    }

    private MvcTestResult get(String path, String token) {
        return mvc.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
    }

    private static String admin() {
        return tokens.token(UUID.randomUUID(), TestTokens.roles("admin"));
    }
}
