package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.e2e.Customers.Customer;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * A Customer's browser: logs in at the gateway through Keycloak's real login page, then calls the
 * API as our web app will. It holds cookies and never a token.
 *
 * <p>It sends {@code Secure} cookies over plain http, as real browsers do only for localhost.
 */
final class Browser {

    static final String SESSION = "flowpay-session";

    private static final String CSRF = "XSRF-TOKEN";
    private static final Pattern FORM_ADDRESS = Pattern.compile("<form[^>]* action=\"([^\"]+)\"");

    private final HttpClient http =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();

    /** By host and port, so the gateway never gets Keycloak's. */
    private final Map<String, Map<String, String>> cookies = new HashMap<>();

    private final List<String> toldByGateway = new ArrayList<>();

    /** Clicks "Log in", fills in Keycloak's form, and lands back on the app. */
    void logIn(Customer customer) {
        HttpResponse<String> start = get("/oauth2/authorization/keycloak");
        HttpResponse<String> loginPage = send(HttpRequest.newBuilder(redirect(start)));
        assertThat(loginPage.statusCode()).as("Keycloak's login page").isEqualTo(200);

        HttpResponse<String> passwordSent =
                send(
                        HttpRequest.newBuilder(formAddress(loginPage.body()))
                                .header("Content-Type", "application/x-www-form-urlencoded")
                                .POST(
                                        HttpRequest.BodyPublishers.ofString(
                                                "username="
                                                        + encode(customer.email())
                                                        + "&password="
                                                        + encode(customer.password()))));
        HttpResponse<String> done = send(HttpRequest.newBuilder(redirect(passwordSent)));
        // A failed login goes to /?login=failed.
        assertThat(redirect(done)).as("where the login ended").hasPath("/").hasNoQuery();
    }

    HttpResponse<String> get(String path) {
        return send(HttpRequest.newBuilder(URI.create(Stack.GATEWAY + path)));
    }

    /** A write as Angular sends it: the CSRF cookie's value repeated in a header. */
    HttpResponse<String> post(String path, String json, Map<String, String> headers) {
        HttpRequest.Builder request =
                HttpRequest.newBuilder(URI.create(Stack.GATEWAY + path))
                        .header("Content-Type", "application/json")
                        .header("X-XSRF-TOKEN", cookie(CSRF))
                        .POST(HttpRequest.BodyPublishers.ofString(json));
        headers.forEach(request::header);
        return send(request);
    }

    /** One of the gateway's cookies. */
    String cookie(String name) {
        String value = cookiesFor(URI.create(Stack.GATEWAY)).get(name);
        assertThat(value).as("cookie %s", name).isNotNull();
        return value;
    }

    /** Puts a cookie back, as someone who had copied it would. */
    void setCookie(String name, String value) {
        cookiesFor(URI.create(Stack.GATEWAY)).put(name, value);
    }

    /** Every header and body the gateway ever sent this browser. */
    List<String> toldByGateway() {
        return List.copyOf(toldByGateway);
    }

    static JsonNode json(HttpResponse<String> response) {
        return Http.json(response.body());
    }

    private HttpResponse<String> send(HttpRequest.Builder request) {
        URI address = request.build().uri();
        Map<String, String> jar = cookiesFor(address);
        if (!jar.isEmpty()) {
            request.header(
                    "Cookie",
                    jar.entrySet().stream()
                            .map(cookie -> cookie.getKey() + "=" + cookie.getValue())
                            .collect(Collectors.joining("; ")));
        }
        HttpResponse<String> response;
        try {
            response =
                    http.send(
                            request.timeout(Duration.ofSeconds(20)).build(),
                            HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        response.headers().allValues("Set-Cookie").forEach(cookie -> store(jar, cookie));
        if (address.toString().startsWith(Stack.GATEWAY)) {
            toldByGateway.add(response.headers().map() + response.body());
        }
        return response;
    }

    private Map<String, String> cookiesFor(URI address) {
        return cookies.computeIfAbsent(address.getAuthority(), _ -> new LinkedHashMap<>());
    }

    /** An empty value is how both servers delete a cookie. */
    private static void store(Map<String, String> jar, String setCookie) {
        String[] pair = setCookie.split(";", 2)[0].split("=", 2);
        if (pair[1].isEmpty()) {
            jar.remove(pair[0]);
        } else {
            jar.put(pair[0], pair[1]);
        }
    }

    private static URI redirect(HttpResponse<String> response) {
        assertThat(response.statusCode())
                .as("a redirect from %s", response.uri().getPath())
                .isEqualTo(302);
        return URI.create(response.headers().firstValue("Location").orElseThrow());
    }

    private static URI formAddress(String page) {
        Matcher form = FORM_ADDRESS.matcher(page);
        assertThat(form.find()).as("a form on the login page").isTrue();
        return URI.create(form.group(1).replace("&amp;", "&"));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
