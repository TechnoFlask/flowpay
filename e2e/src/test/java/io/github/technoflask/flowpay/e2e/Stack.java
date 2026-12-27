package io.github.technoflask.flowpay.e2e;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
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

    static final String GATEWAY = "http://localhost:8080";
    static final String KYC = "http://localhost:8081";
    static final String WALLET = "http://localhost:8082";
    static final String NOTIFICATION = "http://localhost:8083";
    static final String PAYMENT = "http://localhost:8084";
    static final String REPORTING = "http://localhost:8085";
    static final String KEYCLOAK = "http://localhost:9080";
    static final String STRIPE = "http://localhost:8090";

    /** Kafka's EXTERNAL listener in infra/compose.yaml. */
    static final String KAFKA = "localhost:9094";

    /** STRIPE_WEBHOOK_SECRET in compose.e2e.yaml. */
    static final String WEBHOOK_SECRET = "whsec_e2e";

    /** STRIPE_DISPUTE_WEBHOOK_SECRET in compose.e2e.yaml: the dispute endpoint's own. */
    static final String DISPUTE_WEBHOOK_SECRET = "whsec_e2e_disputes";

    /**
     * flowpay.top-ups.payment-window in payment-service's e2e profile. One test waits it out; every
     * other one must pay within it, on a slow machine too.
     */
    static final Duration PAYMENT_WINDOW = Duration.ofSeconds(30);

    private static final String PROJECT = "flowpay-e2e";
    private static final Duration STARTUP = Duration.ofMinutes(10);
    private static final List<String> SERVICES =
            List.of(
                    "kyc-service",
                    "wallet-service",
                    "notification-service",
                    "payment-service",
                    "reporting-service",
                    "gateway-service");

    private static boolean started;

    @Override
    public void beforeAll(ExtensionContext context) throws Exception {
        start(context);
    }

    /** Stops one service's container; its database and Kafka's state stay as they are. */
    static void stop(String service) {
        compose("stop", service);
    }

    /** Starts a stopped service's container again and waits until it is healthy. */
    static void restart(String service, String url) {
        compose("start", service);
        awaitHealthy(List.of(url));
    }

    /** Runs SQL as Postgres's superuser on one database; returns psql's unaligned output. */
    static String psql(String database, String sql) {
        return compose(
                        "exec",
                        "-T",
                        "postgres",
                        "psql",
                        "-U",
                        "postgres",
                        "-d",
                        database,
                        "-v",
                        "ON_ERROR_STOP=1",
                        "-tAc",
                        sql)
                .strip();
    }

    private static synchronized void start(ExtensionContext context) {
        if (started) {
            return;
        }
        // Only what the test needs and what it depends on: no Grafana stack, no Temporal UI.
        List<String> up = new ArrayList<>(List.of("up", "-d", "--build"));
        up.addAll(SERVICES);
        up.add("stripe");
        compose(up.toArray(String[]::new));
        started = true;
        if (!Boolean.getBoolean("flowpay.e2e.keep")) {
            context.getRoot()
                    .getStore(ExtensionContext.Namespace.GLOBAL)
                    .put(Stack.class, (AutoCloseable) () -> compose("down", "-v"));
        }
        awaitHealthy(List.of(KYC, WALLET, NOTIFICATION, PAYMENT, REPORTING, GATEWAY));
    }

    /** Runs {@code docker compose} on this project; returns its output, also kept in the log. */
    private static String compose(String... command) {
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
        Path log = repo.resolve("e2e/build/compose.log");
        try {
            Files.createDirectories(log.getParent());
            Process process =
                    new ProcessBuilder(args)
                            .directory(repo.toFile())
                            .redirectErrorStream(true)
                            .start();
            // Read while it runs, so a chatty command never blocks on a full pipe.
            String output =
                    new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            boolean exited = process.waitFor(STARTUP.toSeconds(), TimeUnit.SECONDS);
            Files.writeString(
                    log,
                    "$ " + String.join(" ", command) + "\n" + output,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
            if (!exited || process.exitValue() != 0) {
                process.destroyForcibly();
                throw new IllegalStateException(
                        "docker compose " + String.join(" ", command) + " failed; see " + log);
            }
            return output;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Compose started the containers; a Spring service is ready only once its health is UP. */
    private static void awaitHealthy(List<String> services) {
        HttpClient http = HttpClient.newHttpClient();
        Instant deadline = Instant.now().plus(STARTUP);
        for (String service : services) {
            while (!up(http, service)) {
                if (Instant.now().isAfter(deadline)) {
                    throw new IllegalStateException(service + " never became healthy");
                }
                sleep(Duration.ofSeconds(2));
            }
        }
    }

    private static boolean up(HttpClient http, String service) {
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
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
