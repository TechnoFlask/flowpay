package io.github.technoflask.flowpay.payment.stripe;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** S-22.6: Stripe's ten dispute statuses in our five. */
class StripeDisputeEventsTest {

    @ParameterizedTest
    @CsvSource({
        "warning_needs_response, INQUIRY",
        "warning_under_review, INQUIRY",
        "needs_response, OPEN",
        "under_review, OPEN",
        "appeal_needs_response, OPEN",
        "appeal_under_review, OPEN",
        "won, WON",
        "lost, LOST",
        "warning_closed, DROPPED",
        "prevented, DROPPED"
    })
    void eachOfStripesStatusesHasOneOfOurs(String stripe, DisputeStatus ours) {
        assertThat(StripeDisputeEvents.status(stripe)).isEqualTo(ours);
    }

    /** One Stripe adds later is left for a human to map. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "brand_new_status", "WON"})
    void aStatusWeDontKnowHasNone(String stripe) {
        assertThat(StripeDisputeEvents.status(stripe)).isNull();
    }
}
