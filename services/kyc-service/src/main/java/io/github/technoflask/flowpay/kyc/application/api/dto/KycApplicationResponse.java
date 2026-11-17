package io.github.technoflask.flowpay.kyc.application.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.KycStatus;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.usecase.GetCurrentKycApplication.CurrentApplication;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A KYC Application as the Customer sees it (D7): its status and timestamps, never the identity
 * details. Absent values are left out of the JSON.
 *
 * @param rejection only for a Rejected application
 * @param reviewRequired the Customer cannot submit again until a review
 * @param canResubmitAt the end of the current Cooldown, if there is one
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record KycApplicationResponse(
        UUID id,
        KycStatus status,
        Instant submittedAt,
        @Nullable Instant decidedAt,
        @Nullable Rejection rejection,
        boolean reviewRequired,
        @Nullable Instant canResubmitAt) {

    /** Shown for every reason that is not Customer-visible. */
    public static final String GENERIC_REJECTION = "We couldn't verify your identity.";

    /**
     * @param code only for a Customer-visible reason: a hidden one such as {@code DUPLICATE_PAN}
     *     would reveal that the PAN is Verified for another Customer
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Rejection(@Nullable String code, String message) {

        static Rejection of(RejectionReason reason) {
            return reason.customerMessage()
                    .map(message -> new Rejection(reason.name(), message))
                    .orElseGet(() -> new Rejection(null, GENERIC_REJECTION));
        }
    }

    /** A just-submitted application: it is open, so there is no Cooldown and no review. */
    public static KycApplicationResponse submitted(KycApplication application) {
        return of(application, false, null);
    }

    public static KycApplicationResponse current(CurrentApplication current) {
        return of(current.application(), current.reviewRequired(), current.canResubmitAt());
    }

    private static KycApplicationResponse of(
            KycApplication application, boolean reviewRequired, @Nullable Instant canResubmitAt) {
        return new KycApplicationResponse(
                application.id(),
                application.status(),
                application.submittedAt(),
                application.decidedAt().orElse(null),
                application.rejectionReason().map(Rejection::of).orElse(null),
                reviewRequired,
                canResubmitAt);
    }
}
