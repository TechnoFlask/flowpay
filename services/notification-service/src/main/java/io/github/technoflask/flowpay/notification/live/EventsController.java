package io.github.technoflask.flowpay.notification.live;

import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** The one stream a browser tab opens, for every kind of live event. */
@RestController
@RequiredArgsConstructor
class EventsController {

    private final EventStreams streams;

    /** Stays open, and sends the caller's own events as they happen. */
    @GetMapping(path = "/v1/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter events(@CurrentCustomerId UUID customerId) {
        return streams.open(customerId);
    }
}
