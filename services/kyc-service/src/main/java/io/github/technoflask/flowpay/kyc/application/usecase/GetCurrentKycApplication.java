package io.github.technoflask.flowpay.kyc.application.usecase;

import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.KycHistory;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionRules;
import io.github.technoflask.flowpay.kyc.application.persistence.KycApplicationRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** The Customer's most recent KYC Application, which the client polls after submitting (D7). */
@Service
public class GetCurrentKycApplication {

    private final KycApplicationRepository applications;
    private final SubmissionRules rules;
    private final Clock clock;

    GetCurrentKycApplication(
            KycApplicationRepository applications, SubmissionRules rules, Clock clock) {
        this.applications = applications;
        this.rules = rules;
        this.clock = clock;
    }

    /**
     * @param reviewRequired the Customer cannot submit again until a review
     * @param canResubmitAt the end of the current Cooldown, if there is one
     */
    public record CurrentApplication(
            KycApplication application, boolean reviewRequired, Optional<Instant> canResubmitAt) {

        public CurrentApplication {
            Objects.requireNonNull(application, "application");
            Objects.requireNonNull(canResubmitAt, "canResubmitAt");
        }
    }

    /**
     * @param customerId the caller's JWT {@code sub}: only their own applications are read
     * @return empty if the Customer has never submitted one
     */
    // One snapshot for both reads, so the flags describe the same state as the application.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<CurrentApplication> handle(UUID customerId) {
        return applications
                .latest(customerId)
                .map(
                        latest -> {
                            KycHistory history = applications.history(customerId);
                            SubmissionCheck check = history.checkSubmission(clock.instant(), rules);
                            return new CurrentApplication(
                                    latest,
                                    check instanceof SubmissionCheck.ReviewRequired,
                                    check instanceof SubmissionCheck.Cooldown cooldown
                                            ? Optional.of(cooldown.until())
                                            : Optional.empty());
                        });
    }
}
