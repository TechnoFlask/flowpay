package io.github.technoflask.flowpay.platform.idempotency;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jooq.JSONB;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Turns a response into what the idempotency key stores, and a stored one back into a response for
 * replay. A replay must be the first answer again: the same status, body and the headers that
 * describe the response ({@code Content-Type}, {@code Location}), marked as a replay.
 */
final class StoredResponseCodec {

    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    /** The headers that describe the response itself; the rest belong to each delivery. */
    private static final String[] STORED_HEADERS = {HttpHeaders.CONTENT_TYPE, HttpHeaders.LOCATION};

    /**
     * A response as stored on its key.
     *
     * @param body null for a response without one
     */
    record StoredResponse(short status, @Nullable JSONB body, JSONB headers) {}

    private final JsonMapper writer;
    private final JsonMapper reader;

    /**
     * @param writer serialises bodies the way MVC writes them; it must have Spring's {@code
     *     ProblemDetail} mixin
     */
    StoredResponseCodec(JsonMapper writer) {
        this.writer = writer;
        // Money is replayed exactly as stored: 100.50 stays 100.50, never a double.
        this.reader =
                writer.rebuild()
                        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                        .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                        .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
                        .build();
    }

    StoredResponse encode(ResponseEntity<?> response) {
        Object body = response.getBody();
        return new StoredResponse(
                (short) response.getStatusCode().value(),
                body == null ? null : JSONB.valueOf(writer.writeValueAsString(body)),
                JSONB.valueOf(writer.writeValueAsString(describingHeaders(response))));
    }

    /** The stored response, as a response again, with {@value #REPLAYED_HEADER} set. */
    ResponseEntity<Object> decode(StoredResponse stored) {
        HttpHeaders headers = storedHeaders(stored);
        headers.set(REPLAYED_HEADER, "true");
        HttpStatusCode status = HttpStatusCode.valueOf(stored.status());
        JSONB storedBody = stored.body();
        Object body = storedBody == null ? null : reader.readTree(storedBody.data());
        if (body instanceof ObjectNode node && isProblem(headers.getContentType())) {
            // Back to a ProblemDetail, so it gets this request's traceId like any other.
            body = problem(node, status);
        }
        return new ResponseEntity<>(body, headers, status);
    }

    private static Map<String, String> describingHeaders(ResponseEntity<?> response) {
        Map<String, String> stored = new LinkedHashMap<>();
        MediaType contentType = contentTypeMvcWillWrite(response);
        if (contentType != null) {
            stored.put(HttpHeaders.CONTENT_TYPE, contentType.toString());
        }
        URI location = response.getHeaders().getLocation();
        if (location != null) {
            stored.put(HttpHeaders.LOCATION, location.toString());
        }
        return stored;
    }

    /** The response's own type, else what MVC picks: problems as problem+json, the rest as JSON. */
    private static @Nullable MediaType contentTypeMvcWillWrite(ResponseEntity<?> response) {
        MediaType contentType = response.getHeaders().getContentType();
        if (contentType != null || response.getBody() == null) {
            return contentType;
        }
        return response.getBody() instanceof ProblemDetail
                ? MediaType.APPLICATION_PROBLEM_JSON
                : MediaType.APPLICATION_JSON;
    }

    private HttpHeaders storedHeaders(StoredResponse stored) {
        HttpHeaders headers = new HttpHeaders();
        JsonNode storedHeaders = reader.readTree(stored.headers().data());
        for (String name : STORED_HEADERS) {
            JsonNode value = storedHeaders.get(name);
            if (value != null && value.isString()) {
                headers.set(name, value.asString());
            }
        }
        return headers;
    }

    private static boolean isProblem(@Nullable MediaType contentType) {
        return contentType != null
                && MediaType.APPLICATION_PROBLEM_JSON.isCompatibleWith(contentType);
    }

    private ProblemDetail problem(ObjectNode node, HttpStatusCode status) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        for (Map.Entry<String, JsonNode> property : node.properties()) {
            String name = property.getKey();
            JsonNode value = property.getValue();
            switch (name) {
                case "status" -> {}
                case "type" -> problem.setType(URI.create(value.asString()));
                case "instance" -> problem.setInstance(URI.create(value.asString()));
                case "title" -> problem.setTitle(value.asString());
                case "detail" -> problem.setDetail(value.asString());
                // The replay gets its own traceId on the way out.
                case "traceId" -> {}
                // Plain Java values, as a handler would have set them: code is a String.
                default -> problem.setProperty(name, reader.treeToValue(value, Object.class));
            }
        }
        return problem;
    }
}
