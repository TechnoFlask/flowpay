package io.github.technoflask.flowpay.notification;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * notification-service consumes events only. libs:contracts also holds Temporal activity contracts,
 * but declares the Temporal SDK compileOnly, so it must not reach this service at runtime.
 */
class ClasspathTest {

    @Test
    void temporalSdkIsNotOnTheClasspath() {
        assertThatThrownBy(() -> Class.forName("io.temporal.activity.ActivityInterface"))
                .isInstanceOf(ClassNotFoundException.class);
    }
}
