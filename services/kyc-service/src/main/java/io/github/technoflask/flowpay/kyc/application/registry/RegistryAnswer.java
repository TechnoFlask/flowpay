package io.github.technoflask.flowpay.kyc.application.registry;

import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import java.util.Objects;

/**
 * The Identity Registry's answer, already in our terms: an adapter maps the registry's own codes to
 * a {@link RejectionReason}, so its vocabulary stays out of the domain.
 */
public sealed interface RegistryAnswer {

    /** The identity details are confirmed. */
    record Confirmed() implements RegistryAnswer {}

    /** The identity details could not be confirmed, for this reason. */
    record Denied(RejectionReason reason) implements RegistryAnswer {

        public Denied {
            Objects.requireNonNull(reason, "reason");
            if (reason == RejectionReason.DUPLICATE_PAN) {
                // Ours alone: found when the application would become Verified, never by the
                // registry.
                throw new IllegalArgumentException("The registry never answers DUPLICATE_PAN");
            }
        }
    }
}
