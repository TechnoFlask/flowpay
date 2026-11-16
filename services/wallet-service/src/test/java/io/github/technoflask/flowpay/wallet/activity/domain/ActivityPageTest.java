package io.github.technoflask.flowpay.wallet.activity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ActivityPageTest {

    private static final Instant T0 = Instant.parse("2026-11-13T10:00:00Z");

    @Test
    void mergesTheSourcesNewestFirst() {
        ActivityItem oldest = item(T0, uuid(1));
        ActivityItem newest = item(T0.plusSeconds(2), uuid(2));
        ActivityItem middle = item(T0.plusSeconds(1), uuid(3));

        ActivityPage page =
                ActivityPage.merge(List.of(List.of(oldest), List.of(newest), List.of(middle)), 10);

        assertThat(page.items()).containsExactly(newest, middle, oldest);
        assertThat(page.next()).isNull();
    }

    /**
     * The tie on one instant goes to the higher ID as Postgres orders UUIDs: unsigned. With {@code
     * UUID.compareTo} the merge would put these two the other way round from each source's {@code
     * ORDER BY id DESC}.
     */
    @Test
    void breaksATieOnTheInstantByTheHigherIdAsPostgresOrdersThem() {
        ActivityItem lowerId = item(T0, UUID.fromString("7fffffff-ffff-7fff-bfff-ffffffffffff"));
        ActivityItem higherId = item(T0, UUID.fromString("80000000-0000-7000-8000-000000000000"));

        ActivityPage page = ActivityPage.merge(List.of(List.of(lowerId), List.of(higherId)), 10);

        assertThat(page.items()).containsExactly(higherId, lowerId);
    }

    @Test
    void anExtraItemMeansAnotherPageThatStartsAfterTheLastOneShown() {
        ActivityItem newest = item(T0.plusSeconds(3), uuid(1));
        ActivityItem middle = item(T0.plusSeconds(2), uuid(2));
        ActivityItem oldest = item(T0.plusSeconds(1), uuid(3));

        ActivityPage page =
                ActivityPage.merge(List.of(List.of(newest, oldest), List.of(middle)), 2);

        assertThat(page.items()).containsExactly(newest, middle);
        assertThat(page.next()).isEqualTo(middle.position());
    }

    @Test
    void exactlyLimitItemsIsTheLastPage() {
        ActivityPage page =
                ActivityPage.merge(List.of(List.of(item(T0, uuid(1)), item(T0, uuid(2)))), 2);

        assertThat(page.items()).hasSize(2);
        assertThat(page.next()).isNull();
    }

    @Test
    void noItemsIsAnEmptyLastPage() {
        ActivityPage page = ActivityPage.merge(List.of(List.of(), List.of()), 10);

        assertThat(page.items()).isEmpty();
        assertThat(page.next()).isNull();
    }

    @Test
    void asksEachSourceForOneMore() {
        assertThat(ActivityPage.fetchSize(10)).isEqualTo(11);
    }

    @Test
    void refusesALimitBelowOne() {
        assertThatIllegalArgumentException().isThrownBy(() -> ActivityPage.merge(List.of(), 0));
        assertThatIllegalArgumentException().isThrownBy(() -> ActivityPage.fetchSize(0));
    }

    private static UUID uuid(int n) {
        return UUID.fromString("019a7c1e-0000-7000-8000-%012d".formatted(n));
    }

    private static ActivityItem item(Instant at, UUID id) {
        return ActivityItem.funding(
                id, Money.parse("100", Currency.INR), ActivityItem.Status.COMPLETED, null, at);
    }
}
