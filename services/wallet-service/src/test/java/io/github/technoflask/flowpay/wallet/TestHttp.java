package io.github.technoflask.flowpay.wallet;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;

/** HTTP plumbing shared by the acceptance tests that call the running service. */
public final class TestHttp {

    private TestHttp() {}

    /** A response read whole, whatever its status: tests assert on errors too. */
    public record Response(int status, HttpHeaders headers, String body) {}

    /** For {@code RestClient…exchange(TestHttp::read)}. */
    public static Response read(HttpRequest request, ConvertibleClientHttpResponse response)
            throws IOException {
        return new Response(
                response.getStatusCode().value(),
                response.getHeaders(),
                new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8));
    }

    /** A fresh Idempotency-Key. */
    public static String newKey() {
        return UUID.randomUUID().toString();
    }
}
