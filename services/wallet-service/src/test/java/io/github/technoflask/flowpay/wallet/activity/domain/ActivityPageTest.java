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
        ActivityItem funding = funding(T0, 1);
        ActivityItem sent = funding(T0.plusSeconds(2), 2);
        ActivityItem received = funding(T0.plusSeconds(1), 3);

        ActivityPage page =
                ActivityPage.merge(List.of(List.of(funding), List.of(sent), List.of(received)), 10);

        assertThat(page.items()).containsExactly(sent, received, funding);
        assertThat(page.next()).isNull();
    }

    @Test
    void breaksATieOnTheInstantByTheHigherIdFirst() {
        ActivityItem lowerId = funding(T0, 1);
        ActivityItem higherId = funding(T0, 2);

        ActivityPage page = ActivityPage.merge(List.of(List.of(lowerId), List.of(higherId)), 10);

        assertThat(page.items()).containsExactly(higherId, lowerId);
    }

    @Test
    void anExtraItemMeansAnotherPageThatStartsAfterTheLastOneShown() {
        ActivityItem newest = funding(T0.plusSeconds(3), 1);
        ActivityItem middle = funding(T0.plusSeconds(2), 2);
        ActivityItem oldest = funding(T0.plusSeconds(1), 3);

        ActivityPage page =
                ActivityPage.merge(List.of(List.of(newest, oldest), List.of(middle)), 2);

        assertThat(page.items()).containsExactly(newest, middle);
        assertThat(page.next()).isEqualTo(middle.position());
    }

    @Test
    void exactlyLimitItemsIsTheLastPage() {
        ActivityPage page = ActivityPage.merge(List.of(List.of(funding(T0, 1), funding(T0, 2))), 2);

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
    void refusesALimitBelowOne() {
        assertThatIllegalArgumentException().isThrownBy(() -> ActivityPage.merge(List.of(), 0));
    }

    private static ActivityItem funding(Instant at, int id) {
        return new ActivityItem(
                new UUID(0x019a7c1e00007000L, 0x8000000000000000L | id),
                ActivityItem.Kind.FUNDING,
                ActivityItem.Direction.IN,
                Money.parse("100", Currency.INR),
                ActivityItem.Status.COMPLETED,
                null,
                null,
                at);
    }
}
