package io.github.technoflask.flowpay.e2e;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * The whole stack in Docker, once per test run: infra/compose.yaml plus e2e/compose.e2e.yaml (the
 * services and WireMock), under its own compose project so it never touches a developer's local
 * stack's containers or volumes. The ports are the local stack's, so stop that one first.
 *
 * <p>Torn down with its volumes at the end, unless {@code -Dflowpay.e2e.keep=true}, for looking
 * around after a failure. Compose's output goes to {@code e2e/build/compose.log}.
 */
final class Stack implements BeforeAllCallback {

    static final String KYC = "http://localhost:8081";
    static final String WALLET = "http://localhost:8082";
    static final String NOTIFICATION = "http://localhost:8083";
    static final String PAYMENT = "http://localhost:8084";
    static final String KEYCLOAK = "http://localhost:9080";
    static final String STRIPE = "http://localhost:8090";

    /** STRIPE_WEBHOOK_SECRET in compose.e2e.yaml. */
    static final String WEBHOOK_SECRET = "whsec_e2e";

    /** flowpay.top-ups.payment-window in payment-service's e2e profile. */
    static final Duration PAYMENT_WINDOW = Duration.ofSeconds(15);

    private static final String PROJECT = "flowpay-e2e";
    private static final Duration STARTUP = Duration.ofMinutes(10);

    private static boolean started;

    @Override
    public void beforeAll(ExtensionContext context) throws Exception {
        start(context);
    }

    private static synchronized void start(ExtensionContext context) throws Exception {
        if (started) {
            return;
        }
        // Only what the test needs and what it depends on: no Grafana stack, no Temporal UI.
        compose(
                "up",
                "-d",
                "--build",
                "kyc-service",
                "wallet-service",
                "notification-service",
                "payment-service",
                "stripe");
        started = true;
        if (!Boolean.getBoolean("flowpay.e2e.keep")) {
            context.getRoot()
                    .getStore(ExtensionContext.Namespace.GLOBAL)
                    .put(Stack.class, (AutoCloseable) () -> compose("down", "-v"));
        }
        awaitHealthy(List.of(KYC, WALLET, NOTIFICATION, PAYMENT));
    }

    private static void compose(String... command) throws IOException, InterruptedException {
        Path repo = Path.of(System.getProperty("flowpay.repo-dir", ".."));
        List<String> args = new ArrayList<>();
        args.addAll(
                List.of(
                        "docker",
                        "compose",
                        "-p",
                        PROJECT,
                        "--env-file",
                        "infra/.env.example",
                        "-f",
                        "infra/compose.yaml",
                        "-f",
                        "e2e/compose.e2e.yaml"));
        args.addAll(List.of(command));
        File log = repo.resolve("e2e/build/compose.log").toFile();
        Files.createDirectories(log.toPath().getParent());
        Process process =
                new ProcessBuilder(args)
                        .directory(repo.toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(ProcessBuilder.Redirect.appendTo(log))
                        .start();
        if (!process.waitFor(STARTUP.toSeconds(), java.util.concurrent.TimeUnit.SECONDS)
                || process.exitValue() != 0) {
            process.destroyForcibly();
            throw new IllegalStateException(
                    "docker compose " + String.join(" ", command) + " failed; see " + log);
        }
    }

    /** Compose started the containers; a Spring service is ready only once its health is UP. */
    private static void awaitHealthy(List<String> services) throws InterruptedException {
        HttpClient http = HttpClient.newHttpClient();
        Instant deadline = Instant.now().plus(STARTUP);
        for (String service : services) {
            while (!up(http, service)) {
                if (Instant.now().isAfter(deadline)) {
                    throw new IllegalStateException(service + " never became healthy");
                }
                Thread.sleep(2_000);
            }
        }
    }

    private static boolean up(HttpClient http, String service) throws InterruptedException {
        try {
            HttpResponse<String> response =
                    http.send(
                            HttpRequest.newBuilder(URI.create(service + "/actuator/health"))
                                    .timeout(Duration.ofSeconds(5))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200 && response.body().contains("\"UP\"");
        } catch (IOException e) {
            return false;
        }
    }
}
