package io.github.technoflask.flowpay.platform.testing;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import org.flywaydb.core.Flyway;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.Network;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * One Postgres per test JVM, set up like {@code infra/compose.yaml}'s: logical WAL, and every
 * service's database and roles created by {@code infra/postgres/init}. A role's password is its
 * name.
 *
 * <p>It sits on {@link #NETWORK} as {@code postgres}, so other containers (Debezium) reach it as in
 * compose.
 */
public final class ServicePostgres {

    /** Shared by the containers of a test JVM. */
    public static final Network NETWORK = Network.newNetwork();

    private static final String[] SERVICES = {
        "kyc", "wallet", "notification", "payment", "reporting"
    };
    private static final String[] ROLES = {"migrator", "app", "debezium"};

    private static final PostgreSQLContainer POSTGRES = start();

    private static final Set<String> MIGRATED = new HashSet<>();

    private ServicePostgres() {}

    /**
     * Migrates the service's database, then points the service's datasource at it as {@code
     * <svc>_app}, as in the service's {@code local} profile.
     */
    public static void register(DynamicPropertyRegistry registry, String service) {
        migrate(service);
        registry.add("spring.datasource.url", () -> jdbcUrl(service));
        registry.add("spring.datasource.username", () -> service + "_app");
        registry.add("spring.datasource.password", () -> service + "_app");
    }

    /**
     * Applies the service's migrations from {@code classpath:db/migration} as {@code
     * <svc>_migrator}, once per test JVM. The service never migrates itself (decision 0.7); this
     * stands in for compose's {@code migrate-*} jobs and the deploy step.
     */
    public static synchronized void migrate(String service) {
        if (!MIGRATED.add(service)) {
            return;
        }
        Flyway.configure(ServicePostgres.class.getClassLoader())
                .dataSource(jdbcUrl(service), service + "_migrator", service + "_migrator")
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    /**
     * Runs SQL as the superuser in the container's own database, outside every service's. For tests
     * that need the server to do work no service role may, such as writing unrelated WAL.
     */
    public static void executeAsSuperuser(String sql) {
        try (Connection connection = POSTGRES.createConnection("");
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Waits until some session in the service's database is blocked on a lock: the loser of a race
     * is really waiting for the winner, not just started. A fixed sleep only hopes so.
     *
     * @throws IllegalStateException if none is within 10 seconds
     */
    public static void awaitLockWait(String service) throws InterruptedException {
        String blocked =
                "SELECT 1 FROM pg_stat_activity WHERE datname = '%s' AND wait_event_type = 'Lock'"
                        .formatted(service);
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        try (Connection connection = POSTGRES.createConnection("");
                Statement statement = connection.createStatement()) {
            while (true) {
                try (ResultSet found = statement.executeQuery(blocked)) {
                    if (found.next()) {
                        return;
                    }
                }
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("Nothing waits on a lock in " + service);
                }
                Thread.sleep(20);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The service database's JDBC URL, from the host. */
    public static String jdbcUrl(String service) {
        return "jdbc:postgresql://%s:%d/%s"
                .formatted(
                        POSTGRES.getHost(),
                        POSTGRES.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT),
                        service);
    }

    private static PostgreSQLContainer start() {
        // Keep in step with infra/compose.yaml, except max_connections: Spring caches one context
        // per distinct test configuration, each with its own pool of 10. It keeps at most 32, so
        // 400 never runs out; a pool left short fails whichever test needs two connections at once.
        PostgreSQLContainer postgres =
                new PostgreSQLContainer("postgres:18.6-alpine")
                        .withCommand(
                                "postgres", "-c", "wal_level=logical", "-c", "max_connections=400")
                        .withNetwork(NETWORK)
                        .withNetworkAliases("postgres")
                        .withCopyFileToContainer(
                                MountableFile.forHostPath(
                                        infraDir().resolve("postgres/init/10-service-databases.sh"),
                                        0755),
                                "/docker-entrypoint-initdb.d/10-service-databases.sh");
        for (String service : SERVICES) {
            for (String role : ROLES) {
                String name = service + "_" + role;
                postgres.withEnv(name.toUpperCase() + "_PASSWORD", name);
            }
        }
        // The init script also creates Temporal's role and databases; tests use Temporal's own
        // in-memory test server, so they stay empty.
        postgres.withEnv("TEMPORAL_DB_PASSWORD", "temporal");
        postgres.start();
        return postgres;
    }

    /** The repository's {@code infra/} directory; the build passes it as a system property. */
    public static Path infraDir() {
        String dir = System.getProperty("flowpay.infra-dir");
        if (dir == null) {
            throw new IllegalStateException(
                    "System property flowpay.infra-dir is not set; the spring-service convention"
                            + " sets it for test tasks");
        }
        return Path.of(dir);
    }
}
