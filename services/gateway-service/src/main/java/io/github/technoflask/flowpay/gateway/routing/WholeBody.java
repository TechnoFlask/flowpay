package io.github.technoflask.flowpay.gateway.routing;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.cloud.gateway.server.mvc.filter.BodyFilterFunctions;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * Reads the client's whole body before the service is called. The gateway library would otherwise
 * read it from the HTTP client's own thread, while sending it on. If the client stalls, the gateway
 * answers a timeout, but that thread keeps reading a connection Tomcat has already given to someone
 * else, and swallows part of their request.
 *
 * <p>It also means a client that stalls or hangs up never looks like a service that doesn't answer,
 * so it can't open the service's circuit breaker.
 */
final class WholeBody {

    /** Far above any request of ours, all small JSON. It is held in memory. */
    static final int LARGEST_BYTES = 1024 * 1024;

    private WholeBody() {}

    static ServerRequest readFirst(ServerRequest request) {
        byte[] body;
        try {
            body = request.servletRequest().getInputStream().readNBytes(LARGEST_BYTES + 1);
        } catch (IOException e) {
            // Tomcat stopped waiting for the rest, or the client is gone and won't see this.
            throw new ResponseStatusException(
                    HttpStatus.REQUEST_TIMEOUT, "The request body didn't arrive in full.", e);
        }
        if (body.length > LARGEST_BYTES) {
            throw new ResponseStatusException(
                    HttpStatus.CONTENT_TOO_LARGE, "The request body is larger than 1 MB.");
        }
        MvcUtils.putAttribute(
                request, MvcUtils.CACHED_REQUEST_BODY_ATTR, new ByteArrayInputStream(body));
        return BodyFilterFunctions.adaptCachedBody().apply(request);
    }
}
