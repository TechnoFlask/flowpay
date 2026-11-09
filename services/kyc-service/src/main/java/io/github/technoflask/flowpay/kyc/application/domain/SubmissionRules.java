package io.github.technoflask.flowpay.kyc.application.domain;

import java.util.Objects;

/**
 * The configurable part of the refusal rules (D1).
 *
 * @param reviewCap rejections that make a Customer Review Required (M1 has no review, so every
 *     rejection counts)
 */
public record SubmissionRules(int reviewCap, CooldownSchedule cooldowns) {

    public SubmissionRules {
        if (reviewCap < 1) {
            throw new IllegalArgumentException("The review cap must be at least 1");
        }
        Objects.requireNonNull(cooldowns, "cooldowns");
    }
}
