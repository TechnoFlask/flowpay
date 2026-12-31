package io.github.technoflask.flowpay.notification.live;

import static org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter.DataWithMediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The open streams, one per browser tab, and what is sent to them.
 *
 * <p>Kept in memory, so this works with one copy of the service. With two, a tab connected to one
 * would miss the events the other handles; they would have to pass events on to each other.
 *
 * <p>Losing an event is harmless: a browser reconnects by itself, and the web app fetches
 * everything again when it does.
 */
@Component
class EventStreams {

    /**
     * The token is checked only when a stream opens, so none stays open for long. The gateway cuts
     * it a minute later ({@code flowpay.gateway.event-stream-timeout}), and logs that as an error.
     */
    private static final Duration LONGEST_OPEN = Duration.ofMinutes(5);

    private final Set<OpenStream> open = ConcurrentHashMap.newKeySet();

    SseEmitter open(UUID customerId) {
        SseEmitter emitter = new SseEmitter(LONGEST_OPEN.toMillis());
        OpenStream stream = new OpenStream(customerId, emitter);
        emitter.onCompletion(() -> open.remove(stream));
        emitter.onTimeout(emitter::complete);
        open.add(stream);
        // Without a first byte the gateway holds the answer back, and the tab waits to be
        // connected.
        send(stream, event().comment("open").build());
        return emitter;
    }

    /** After the commit, so a tab that looks again at once finds what the event is about. */
    @TransactionalEventListener
    void on(LiveEvent event) {
        sendToEach(
                stream -> stream.customerId().equals(event.customerId()),
                event().data(Map.of("type", event.type())).build());
    }

    /**
     * Sends every stream a comment, which browsers ignore. It keeps the connections in use, and
     * finds the tabs that are gone: only a failed send tells.
     */
    void heartbeat() {
        sendToEach(_ -> true, event().comment("still here").build());
    }

    /** A shutdown waits for open requests, and a stream would never end by itself in time. */
    @EventListener(ContextClosedEvent.class)
    void closeAll() {
        open.forEach(stream -> stream.emitter().complete());
    }

    int count() {
        return open.size();
    }

    /** Each on a thread of its own: a slow browser holds up neither the others nor Kafka. */
    private void sendToEach(Predicate<OpenStream> chosen, Set<DataWithMediaType> message) {
        open.stream()
                .filter(chosen)
                .forEach(stream -> Thread.startVirtualThread(() -> send(stream, message)));
    }

    private void send(OpenStream stream, Set<DataWithMediaType> message) {
        try {
            stream.emitter().send(message);
        } catch (IOException | IllegalStateException e) {
            // The tab is gone, or its stream has just been closed. Nothing to tell it any more.
            open.remove(stream);
        }
    }

    private record OpenStream(UUID customerId, SseEmitter emitter) {}
}
