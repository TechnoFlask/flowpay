package io.github.technoflask.flowpay.kyc.application.domain;

import java.time.Instant;
import java.util.Objects;

/** Whether a Customer may submit a KYC Application now: {@link Allowed} or a {@link Refusal}. */
public sealed interface SubmissionCheck {

    record Allowed() implements SubmissionCheck {}

    /** Each refusal is one problem code (m1-features.md). */
    sealed interface Refusal extends SubmissionCheck {}

    record AlreadyVerified() implements Refusal {}

    /** Also what a Blocked Customer will see, once Blocked exists. */
    record ReviewRequired() implements Refusal {}

    record ApplicationOpen() implements Refusal {}

    /**
     * @param until when the Customer may submit again
     */
    record Cooldown(Instant until) implements Refusal {

        public Cooldown {
            Objects.requireNonNull(until, "until");
        }
    }
}
