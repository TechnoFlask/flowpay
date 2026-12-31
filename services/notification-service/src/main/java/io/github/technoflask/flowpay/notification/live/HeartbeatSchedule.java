package io.github.technoflask.flowpay.notification.live;

import io.github.technoflask.flowpay.platform.schedule.FixedDelaySchedule;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Sends the heartbeat while the service runs. */
@Configuration(proxyBeanMethods = false)
class HeartbeatSchedule {

    /** A tab that is gone is noticed within this long. */
    private static final Duration INTERVAL = Duration.ofSeconds(30);

    @Bean
    FixedDelaySchedule eventStreamHeartbeat(EventStreams streams) {
        return new FixedDelaySchedule("event-stream-heartbeat", streams::heartbeat, INTERVAL);
    }
}
