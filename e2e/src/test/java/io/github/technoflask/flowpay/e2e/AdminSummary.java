package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * reporting-service's admin summary (#69), read as the dashboard reads it, and what grew between
 * two reads (#70).
 *
 * <p>The summary covers everything the stack ever did, and other tests add to it, so a test never
 * checks a total: it reads a {@link Snapshot} before acting and checks how much each total grew.
 * Two rules keep that exact:
 *
 * <ul>
 *   <li><b>A quiet baseline.</b> Events from an earlier test may still be on their way through
 *       Debezium and Kafka. {@link #quiet} waits until two reads a few seconds apart agree.
 *   <li><b>Midnight.</b> A read just before IST midnight and one just after have different todays.
 *       Growth is counted over the days the later read has, each against the same day in the
 *       earlier one (absent there is zero): a fact lands on today or tomorrow, both in it, and the
 *       day that dropped off the front had nothing new.
 * </ul>
 */
final class AdminSummary {

    /** Enough for today and yesterday: a fact made during a test lands on one of them. */
    static final int DAYS = 2;

    /** How long a projection takes to show an event: outbox, Debezium, Kafka, the listener. */
    static final Duration PROJECTED = Duration.ofSeconds(30);

    private static final Duration QUIET_GAP = Duration.ofSeconds(3);
    private static final Duration QUIET_AT_MOST = Duration.ofSeconds(90);

    private AdminSummary() {}

    /**
     * One currency's sum and count. Trailing zeros are dropped, so 100 and 100.00 are equal and two
     * snapshots compare with {@code equals}.
     */
    record Total(BigDecimal sum, long count) {

        static final Total NONE = new Total(BigDecimal.ZERO, 0);

        Total {
            sum = sum.stripTrailingZeros();
        }

        static Total of(String sum, long count) {
            return new Total(new BigDecimal(sum), count);
        }

        Total minus(Total other) {
            return new Total(sum.subtract(other.sum), count - other.count);
        }

        Total plus(Total other) {
            return new Total(sum.add(other.sum), count + other.count);
        }
    }

    /** One read: each day's totals per currency, the Wallet count, the disputes per status. */
    record Snapshot(
            Map<LocalDate, Map<String, Total>> payIns,
            Map<LocalDate, Map<String, Total>> transfers,
            long wallets,
            Map<String, Map<String, Total>> disputes) {

        Total payInsSince(Snapshot before, String currency) {
            return grown(before.payIns, payIns, currency);
        }

        Total transfersSince(Snapshot before, String currency) {
            return grown(before.transfers, transfers, currency);
        }

        long walletsSince(Snapshot before) {
            return wallets - before.wallets;
        }

        /** {@code status} is the response's key: {@code open}, {@code won} or {@code lost}. */
        Total disputesSince(Snapshot before, String status, String currency) {
            return at(disputes, status, currency).minus(at(before.disputes, status, currency));
        }
    }

    /** GET /v1/admin/summary with any token, or none ({@code null}); the answer as it came. */
    static Http.Response get(@Nullable String token, String query) {
        String url = Stack.REPORTING + "/v1/admin/summary" + query;
        return token == null ? Http.getAnonymous(url) : Http.get(url, token);
    }

    /** The last {@link #DAYS} days and the stocks now; 200 or the test fails. */
    static Snapshot read(String adminToken) {
        return read(adminToken, DAYS);
    }

    static Snapshot read(String adminToken, int days) {
        Http.Response response = get(adminToken, "?days=" + days);
        assertThat(response.status()).as("summary: %s", response.body()).isEqualTo(200);
        return parse(response.body());
    }

    /** A read nothing is still flowing into: two reads {@link #QUIET_GAP} apart agree. */
    static Snapshot quiet(String adminToken) {
        return quiet(adminToken, DAYS);
    }

    static Snapshot quiet(String adminToken, int days) {
        Instant deadline = Instant.now().plus(QUIET_AT_MOST);
        Snapshot last = read(adminToken, days);
        while (Instant.now().isBefore(deadline)) {
            sleep(QUIET_GAP);
            Snapshot now = read(adminToken, days);
            if (now.equals(last)) {
                return now;
            }
            last = now;
        }
        throw new IllegalStateException("the summary never stopped changing: " + last);
    }

    private static Snapshot parse(JsonNode body) {
        Map<LocalDate, Map<String, Total>> payIns = new HashMap<>();
        Map<LocalDate, Map<String, Total>> transfers = new HashMap<>();
        for (JsonNode day : body.get("days")) {
            LocalDate date = LocalDate.parse(day.get("day").asString());
            payIns.put(date, totals(day.get("payIns")));
            transfers.put(date, totals(day.get("transfers")));
        }
        JsonNode now = body.get("now");
        Map<String, Map<String, Total>> disputes = new HashMap<>();
        for (String status : Set.of("open", "won", "lost")) {
            disputes.put(status, totals(now.get("disputes").get(status)));
        }
        return new Snapshot(payIns, transfers, now.get("wallets").asLong(), disputes);
    }

    private static Map<String, Total> totals(JsonNode list) {
        Map<String, Total> totals = new HashMap<>();
        for (JsonNode total : list) {
            totals.put(
                    total.get("currency").asString(),
                    Total.of(total.get("sum").asString(), total.get("count").asLong()));
        }
        return totals;
    }

    private static Total grown(
            Map<LocalDate, Map<String, Total>> before,
            Map<LocalDate, Map<String, Total>> after,
            String currency) {
        Total grown = Total.NONE;
        for (LocalDate day : after.keySet()) {
            grown = grown.plus(at(after, day, currency).minus(at(before, day, currency)));
        }
        return grown;
    }

    private static <K> Total at(Map<K, Map<String, Total>> totals, K key, String currency) {
        return totals.getOrDefault(key, Map.of()).getOrDefault(currency, Total.NONE);
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
