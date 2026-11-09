package io.github.technoflask.flowpay.platform.authz;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A policy's answer. Sealed rather than a boolean so a Deny carries its reason, and so a later
 * outcome (say, a step-up Challenge) breaks every exhaustive {@code switch} until it is handled.
 */
public sealed interface Decision {

    static Allow allow() {
        return new Allow();
    }

    /** For another Customer's resource: answered as if it did not exist (404). */
    static Deny conceal(String reason) {
        return new Deny(reason, Exposure.CONCEAL);
    }

    /** For a gate that reveals nothing, such as a role or the caller's own frozen Wallet (403). */
    static Deny forbid(String reason) {
        return new Deny(reason, Exposure.FORBID);
    }

    record Allow() implements Decision {}

    /**
     * @param reason UPPER_SNAKE_CASE, stable once published: it is audited, and a forbidden caller
     *     gets it as the problem {@code code}
     */
    record Deny(String reason, Exposure exposure) implements Decision {

        /**
         * The same format as {@code Problems.CODE_FORMAT}, copied rather than referenced because
         * the authz package must stay free of Spring (Problems is built on Spring's ProblemDetail).
         */
        private static final Pattern REASON = Pattern.compile("[A-Z][A-Z0-9]*(_[A-Z0-9]+)*");

        public Deny {
            Objects.requireNonNull(exposure, "exposure");
            if (reason == null || !REASON.matcher(reason).matches()) {
                throw new IllegalArgumentException(
                        "Deny reason must be UPPER_SNAKE_CASE: " + reason);
            }
        }
    }

    /** What a denied caller may learn (ADR-0010). */
    enum Exposure {
        CONCEAL,
        FORBID
    }
}
