package io.github.technoflask.flowpay.payment.stripe.reconciliation;

import com.stripe.StripeClient;
import com.stripe.exception.InvalidRequestException;
import com.stripe.model.BalanceTransaction;
import com.stripe.model.BalanceTransactionSource;
import com.stripe.model.Charge;
import com.stripe.model.StripeCollection;
import com.stripe.param.BalanceTransactionListParams;
import io.github.technoflask.flowpay.payment.reconciliation.domain.LineCategory;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderAmount;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement;
import io.github.technoflask.flowpay.payment.stripe.StripeCalls;
import io.github.technoflask.flowpay.payment.stripe.StripeDisputeStatuses;
import io.github.technoflask.flowpay.payment.stripe.StripeProperties;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * {@link ProviderStatement} on Stripe (S-24). The statement is Stripe's balance transactions, with
 * each one's source object expanded in the same call, so a refund or dispute line carries the
 * PaymentIntent we match on and the object's own amount and currency (S-24.1, S-24.5). A line's
 * kind is its {@code reporting_category}; the others (payouts, fees, …) are skipped.
 */
@Component
@RequiredArgsConstructor
class StripeStatement implements ProviderStatement {

    /** Stripe's error code for an id it doesn't know. */
    static final String RESOURCE_MISSING = "resource_missing";

    private final StripeClient stripe;
    private final StripeProperties properties;

    @Override
    public Page page(Instant from, Instant to, @Nullable String after) {
        BalanceTransactionListParams.Builder params =
                BalanceTransactionListParams.builder()
                        .setCreated(
                                BalanceTransactionListParams.Created.builder()
                                        .setGte(from.getEpochSecond())
                                        .setLt(to.getEpochSecond())
                                        .build())
                        .setLimit((long) PAGE_SIZE)
                        .addExpand("data.source");
        if (after != null) {
            params.setStartingAfter(after);
        }
        StripeCollection<BalanceTransaction> page =
                call(() -> stripe.v1().balanceTransactions().list(params.build()));
        List<Line> lines = new ArrayList<>();
        @Nullable String last = null;
        for (BalanceTransaction transaction : page.getData()) {
            last = transaction.getId();
            LineCategory category = category(transaction.getReportingCategory());
            if (category != null) {
                lines.add(line(transaction, category));
            }
        }
        return new Page(lines, Boolean.TRUE.equals(page.getHasMore()) ? last : null);
    }

    @Override
    public Optional<Payment> payment(String paymentIntentId) {
        return found(() -> stripe.v1().paymentIntents().retrieve(paymentIntentId))
                .map(
                        intent ->
                                new Payment(
                                        "succeeded".equals(intent.getStatus()),
                                        amount(intent.getAmountReceived(), intent.getCurrency())));
    }

    @Override
    public Optional<ProviderStatement.Refund> refund(String refundId) {
        return found(() -> stripe.v1().refunds().retrieve(refundId))
                .map(
                        refund ->
                                new ProviderStatement.Refund(
                                        refundStatus(refund),
                                        amount(refund.getAmount(), refund.getCurrency())));
    }

    @Override
    public Optional<ProviderStatement.Dispute> dispute(String disputeId) {
        return found(() -> stripe.v1().disputes().retrieve(disputeId))
                .map(
                        dispute ->
                                new ProviderStatement.Dispute(
                                        StripeDisputeStatuses.ours(dispute.getStatus()),
                                        String.valueOf(dispute.getStatus()),
                                        amount(dispute.getAmount(), dispute.getCurrency())));
    }

    /** Stripe's reporting categories for the movements the check reads; null for the rest. */
    static @Nullable LineCategory category(@Nullable String reportingCategory) {
        return switch (String.valueOf(reportingCategory)) {
            case "charge" -> LineCategory.CHARGE;
            case "refund" -> LineCategory.REFUND;
            case "refund_failure" -> LineCategory.REFUND_FAILURE;
            case "dispute" -> LineCategory.DISPUTE;
            case "dispute_reversal" -> LineCategory.DISPUTE_REVERSAL;
            default -> null;
        };
    }

    private static Line line(BalanceTransaction transaction, LineCategory category) {
        ProviderAmount fee = amount(transaction.getFee(), transaction.getCurrency());
        BalanceTransactionSource source = transaction.getSourceObject();
        return switch (source) {
            case Charge charge when category == LineCategory.CHARGE ->
                    new Line(
                            transaction.getId(),
                            category,
                            charge.getId(),
                            charge.getPaymentIntent(),
                            amount(charge.getAmount(), charge.getCurrency()),
                            fee);
            case com.stripe.model.Refund refund
                    when category == LineCategory.REFUND
                            || category == LineCategory.REFUND_FAILURE ->
                    new Line(
                            transaction.getId(),
                            category,
                            refund.getId(),
                            refund.getPaymentIntent(),
                            amount(refund.getAmount(), refund.getCurrency()),
                            fee);
            case com.stripe.model.Dispute dispute
                    when category == LineCategory.DISPUTE
                            || category == LineCategory.DISPUTE_REVERSAL ->
                    new Line(
                            transaction.getId(),
                            category,
                            dispute.getId(),
                            dispute.getPaymentIntent(),
                            amount(dispute.getAmount(), dispute.getCurrency()),
                            fee);
            case null, default ->
                    // Stripe's own pairing of category and source; retrying won't change it.
                    throw new RejectedException(
                            "Balance transaction "
                                    + transaction.getId()
                                    + " is a "
                                    + category
                                    + " with source "
                                    + transaction.getSource()
                                    + " of an unexpected type",
                            null);
        };
    }

    private static RefundStatus refundStatus(com.stripe.model.Refund refund) {
        return switch (String.valueOf(refund.getStatus())) {
            case "pending", "requires_action" -> RefundStatus.PENDING;
            case "succeeded" -> RefundStatus.SUCCEEDED;
            case "failed" -> RefundStatus.FAILED;
            case "canceled" -> RefundStatus.CANCELED;
            default ->
                    throw new RejectedException(
                            "Refund "
                                    + refund.getId()
                                    + " has an unknown status "
                                    + refund.getStatus(),
                            null);
        };
    }

    private static ProviderAmount amount(@Nullable Long minorUnits, @Nullable String currency) {
        if (minorUnits == null || currency == null) {
            throw new RejectedException("Stripe sent an object without an amount", null);
        }
        return new ProviderAmount(minorUnits, currency);
    }

    /** One retrieve; empty when Stripe doesn't know the id. */
    private <T> Optional<T> found(StripeCalls.StripeCall<T> request) {
        try {
            return Optional.of(call(request));
        } catch (RejectedException e) {
            if (e.getCause() instanceof InvalidRequestException invalid
                    && RESOURCE_MISSING.equals(invalid.getCode())) {
                return Optional.empty();
            }
            throw e;
        }
    }

    private <T> T call(StripeCalls.StripeCall<T> request) {
        return StripeCalls.call(properties, request, RejectedException::new);
    }
}
