package io.github.technoflask.flowpay.platform.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ConsumedEventTest {

    private static final UUID ID = UUID.randomUUID();

    @Test
    void theRequiredTimeIsTheEventsOwn() {
        OffsetDateTime time = OffsetDateTime.parse("2026-12-01T10:00:00Z");

        assertThat(event(time).requiredTime()).isEqualTo(time);
    }

    @Test
    void aMissingRequiredTimeIsNeverRetried() {
        assertThatThrownBy(() -> event(null).requiredTime())
                .isInstanceOf(NonRetryableEventException.class)
                .hasMessage("flowpay.test.Happened " + ID + " has no ce_time");
    }

    private static ConsumedEvent<String> event(@Nullable OffsetDateTime time) {
        return new ConsumedEvent<>(ID, "flowpay.test.Happened", 1, "subject", time, "payload");
    }
}
