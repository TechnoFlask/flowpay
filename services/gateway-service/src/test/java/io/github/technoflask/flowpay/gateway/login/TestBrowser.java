package io.github.technoflask.flowpay.gateway.login;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * One browser: keeps the gateway's cookies, sends them back, and follows redirects one at a time.
 * Everything it was ever told is in {@link #seen}, to check that no token is.
 */
final class TestBrowser {

    static final String SESSION = "flowpay-session";
    static final String CSRF = "XSRF-TOKEN";

    private final HttpClient http =
            HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final String gateway;

    final Map<String, String> cookies = new LinkedHashMap<>();
    final List<String> seen = new ArrayList<>();

    TestBrowser(int port) {
        gateway = "http://localhost:" + port;
    }

    /** Clicks "Log in" and follows Keycloak's redirects back. Returns the last answer. */
    HttpResponse<String> logIn() {
        return follow(get("/oauth2/authorization/keycloak"));
    }

    /** Opens the login page's address, and then the one it sends the browser back to. */
    HttpResponse<String> follow(HttpResponse<String> redirect) {
        HttpResponse<String> backFromKeycloak = send(HttpRequest.newBuilder(location(redirect)));
        return send(HttpRequest.newBuilder(location(backFromKeycloak)));
    }

    HttpResponse<String> get(String path) {
        return send(HttpRequest.newBuilder(URI.create(gateway + path)));
    }

    /** A write as Angular sends it, with the CSRF cookie's value in the header. */
    HttpResponse<String> post(String path) {
        return post(path, Objects.requireNonNull(cookies.get(CSRF), "no CSRF cookie yet"));
    }

    HttpResponse<String> post(String path, String csrfHeader) {
        return send(
                HttpRequest.newBuilder(URI.create(gateway + path))
                        .header("X-XSRF-TOKEN", csrfHeader)
                        .POST(HttpRequest.BodyPublishers.noBody()));
    }

    /** A write another site made this browser send: our cookies, and no header. */
    HttpResponse<String> forgedPost(String path) {
        return send(
                HttpRequest.newBuilder(URI.create(gateway + path))
                        .POST(HttpRequest.BodyPublishers.noBody()));
    }

    static URI location(HttpResponse<?> response) {
        return URI.create(response.headers().firstValue("Location").orElseThrow());
    }

    private HttpResponse<String> send(HttpRequest.Builder request) {
        boolean toGateway = request.build().uri().toString().startsWith(gateway);
        if (toGateway && !cookies.isEmpty()) {
            request.header(
                    "Cookie",
                    cookies.entrySet().stream()
                            .map(cookie -> cookie.getKey() + "=" + cookie.getValue())
                            .collect(Collectors.joining("; ")));
        }
        HttpResponse<String> response;
        try {
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        response.headers().allValues("Set-Cookie").forEach(this::store);
        seen.add(response.headers().map() + response.body());
        return response;
    }

    private void store(String setCookie) {
        String[] pair = setCookie.split(";", 2)[0].split("=", 2);
        if (pair[1].isEmpty() || setCookie.contains("Max-Age=0")) {
            cookies.remove(pair[0]);
        } else {
            cookies.put(pair[0], pair[1]);
        }
    }
}
