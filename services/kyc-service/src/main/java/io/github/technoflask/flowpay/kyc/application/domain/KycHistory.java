package io.github.technoflask.flowpay.kyc.application.domain;

import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck.Allowed;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck.AlreadyVerified;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck.ApplicationOpen;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck.Cooldown;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck.ReviewRequired;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * One Customer's KYC Applications, oldest or newest first: order does not matter. Review Required
 * and the Cooldown are derived from it; nothing is stored for them.
 *
 * <p>The checks are a Java read, so two submissions can race past them. The database closes that:
 * {@code uq_kyc_application_open_customer} lets only one of them insert. Already Verified needs no
 * index of its own, because an application only becomes Verified while it is the Customer's one
 * open application.
 */
public final class KycHistory {

    private final List<KycApplication> applications;

    public KycHistory(List<KycApplication> applications) {
        this.applications = List.copyOf(applications);
        long customers =
                this.applications.stream().map(KycApplication::customerId).distinct().count();
        if (customers > 1) {
            throw new IllegalArgumentException("A history holds one Customer's applications");
        }
    }

    /**
     * The most recently submitted application; empty if the Customer has never submitted one.
     * UUIDv7 ids sort by creation, so they break a tie in {@code submittedAt}.
     */
    public Optional<KycApplication> latest() {
        return applications.stream()
                .max(
                        Comparator.comparing(KycApplication::submittedAt)
                                .thenComparing(KycApplication::id));
    }

    /** Rejections since the latest review; M1 has no review, so every rejection counts. */
    public int rejectionCount() {
        return rejected().size();
    }

    /**
     * Whether the latest rejection brought the count to the cap, so the Customer just became Review
     * Required and {@code KycReviewRequired} is published. Exactly equal, so it fires once: Review
     * Required refuses new submissions, so the count can't pass the cap in M1.
     */
    public boolean reachedReviewCap(SubmissionRules rules) {
        return rejectionCount() == rules.reviewCap();
    }

    /** In D1's order: Already Verified, Review Required, Application Open, Cooldown. */
    public SubmissionCheck checkSubmission(Instant now, SubmissionRules rules) {
        if (applications.stream().anyMatch(a -> a.status() == KycStatus.VERIFIED)) {
            return new AlreadyVerified();
        }
        List<KycApplication> rejected = rejected();
        if (rejected.size() >= rules.reviewCap()) {
            return new ReviewRequired();
        }
        if (applications.stream().anyMatch(KycApplication::isOpen)) {
            return new ApplicationOpen();
        }
        if (!rejected.isEmpty()) {
            Instant latest =
                    rejected.stream()
                            .map(a -> a.decidedAt().orElseThrow())
                            .max(Comparator.naturalOrder())
                            .orElseThrow();
            Instant until = latest.plus(rules.cooldowns().after(rejected.size()));
            if (now.isBefore(until)) {
                return new Cooldown(until);
            }
        }
        return new Allowed();
    }

    private List<KycApplication> rejected() {
        return applications.stream().filter(a -> a.status() == KycStatus.REJECTED).toList();
    }
}
