package io.github.technoflask.flowpay.payment.topup.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.RefundStatus;
import org.junit.jupiter.api.Test;

/** Stripe's refund webhooks as the workflow keeps them (S-21.7): the more final answer wins. */
class RefundNewsTest {

    private static final String RE = "re_1";

    private final RefundNews news = new RefundNews();

    /** Webhooks arrive out of order: a late "succeeded" doesn't undo a failure. */
    @Test
    void aFailureOutranksASuccessHeardAfterIt() {
        news.hear(refund(RefundStatus.FAILED));
        news.hear(refund(RefundStatus.SUCCEEDED));

        assertThat(news.about(RE).status()).isEqualTo(RefundStatus.FAILED);
        assertThat(news.hasFailed(RE)).isTrue();
    }

    /** A webhook that beat the activity's result is not lost: it outranks the pending reply. */
    @Test
    void newsHeardBeforeTheReplyOutranksAPendingReply() {
        news.hear(refund(RefundStatus.SUCCEEDED));

        assertThat(news.latest(refund(RefundStatus.PENDING)).status())
                .isEqualTo(RefundStatus.SUCCEEDED);
    }

    @Test
    void aSuccessIsDecidedButNotFailed() {
        news.hear(refund(RefundStatus.SUCCEEDED));

        assertThat(news.isDecided(RE)).isTrue();
        assertThat(news.hasFailed(RE)).isFalse();
    }

    @Test
    void aCancelCountsAsAFailure() {
        news.hear(refund(RefundStatus.CANCELED));

        assertThat(news.hasFailed(RE)).isTrue();
    }

    @Test
    void anotherRefundsNewsSaysNothingAboutThisOne() {
        news.hear(new Refund("re_other", RefundStatus.FAILED, null));

        assertThat(news.isDecided(RE)).isFalse();
        assertThat(news.hasFailed(RE)).isFalse();
        assertThat(news.latest(refund(RefundStatus.PENDING)).status())
                .isEqualTo(RefundStatus.PENDING);
        assertThatThrownBy(() -> news.about(RE)).isInstanceOf(IllegalStateException.class);
    }

    private static Refund refund(RefundStatus status) {
        return new Refund(RE, status, null);
    }
}
