package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.RefundStatus;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * What Stripe's webhooks have said about refunds, kept by {@code re_} id (S-21.7). Kept, not just
 * awaited, because a webhook can arrive before the RefundPayment activity's own result.
 *
 * <p>Webhooks arrive out of order, so the more final answer wins: pending, then succeeded, then
 * failed or canceled. A success can turn into a failure, never the other way.
 *
 * <p>Fed by the workflow's signal methods, read by {@link RefundCompensation}; both run on the
 * workflow's threads, one at a time, so a plain map is enough.
 */
final class RefundNews {

    private final Map<String, Refund> byId = new HashMap<>();

    void hear(Refund news) {
        byId.merge(news.id(), news, RefundNews::later);
    }

    /** The more final of what we know and what the webhooks said about the same refund. */
    Refund latest(Refund known) {
        return later(known, byId.get(known.id()));
    }

    /** Stripe has said how this refund ended (succeeded, failed or canceled). */
    boolean isDecided(String refundId) {
        Refund news = byId.get(refundId);
        return news != null && news.status() != RefundStatus.PENDING;
    }

    /** Stripe has said this refund failed or was canceled. */
    boolean hasFailed(String refundId) {
        Refund news = byId.get(refundId);
        return news != null && isFailure(news);
    }

    /** What the webhooks said; call only after {@link #isDecided} or {@link #hasFailed}. */
    Refund about(String refundId) {
        Refund news = byId.get(refundId);
        if (news == null) {
            throw new IllegalStateException("No news about refund " + refundId);
        }
        return news;
    }

    static boolean isFailure(Refund refund) {
        return refund.status() == RefundStatus.FAILED || refund.status() == RefundStatus.CANCELED;
    }

    private static Refund later(Refund known, @Nullable Refund news) {
        if (news == null) {
            return known;
        }
        return rank(news.status()) > rank(known.status()) ? news : known;
    }

    private static int rank(RefundStatus status) {
        return switch (status) {
            case PENDING -> 0;
            case SUCCEEDED -> 1;
            case FAILED, CANCELED -> 2;
        };
    }
}
