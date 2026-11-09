package io.github.technoflask.flowpay.kyc.application.domain;

import java.time.Duration;
import java.util.List;

/**
 * How long a Customer waits after each rejection before submitting again. Step {@code n} applies
 * after the {@code n}th rejection; past the last step, the last one stays.
 */
public record CooldownSchedule(List<Duration> steps) {

    public CooldownSchedule {
        steps = List.copyOf(steps);
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("A cooldown schedule needs at least one step");
        }
        for (int i = 0; i < steps.size(); i++) {
            if (!steps.get(i).isPositive()) {
                throw new IllegalArgumentException("Cooldown steps must be positive");
            }
            if (i > 0 && steps.get(i).compareTo(steps.get(i - 1)) < 0) {
                throw new IllegalArgumentException("Cooldown steps must not shrink");
            }
        }
    }

    public Duration after(int rejections) {
        if (rejections < 1) {
            throw new IllegalArgumentException("A cooldown follows a rejection");
        }
        return steps.get(Math.min(rejections, steps.size()) - 1);
    }
}
