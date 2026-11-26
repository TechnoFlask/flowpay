package io.github.technoflask.flowpay.e2e;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.GroupListing;

/**
 * An operator's hands on reporting-service's projections (services/reporting-service/docs/
 * schema.md, "Rebuilding a projection"): its container, its database as Postgres's superuser, and
 * its consumer groups in Kafka.
 */
final class ReportingProjections {

    private static final String SERVICE = "reporting-service";
    private static final String DATABASE = "reporting";

    /** Every consumer group's name starts with the service's (schema.md, "Consumer groups"). */
    private static final String GROUP_PREFIX = SERVICE + ".";

    private ReportingProjections() {}

    /** Stops the service: its consumers leave their groups, so the groups can be deleted. */
    static void stop() {
        Stack.stop(SERVICE);
    }

    static void start() {
        Stack.restart(SERVICE, Stack.REPORTING);
    }

    /** How many events the projections have processed, as their inbox remembers. */
    static long inboxRows() {
        return Long.parseLong(Stack.psql(DATABASE, "SELECT count(*) FROM inbox"));
    }

    /** The documented rebuild's first half: forget which events were processed. */
    static void forgetProcessed() {
        Stack.psql(DATABASE, "DELETE FROM inbox");
    }

    /** Every row of every table: a database lost and restored empty. */
    static void wipe() {
        Stack.psql(DATABASE, "TRUNCATE inbox, funding_fact, transfer_fact, wallet, dispute");
    }

    /**
     * Deletes the service's consumer groups. With no committed offsets, each group starts again
     * from the earliest record still on its topic ({@code auto-offset-reset: earliest}).
     */
    static void forgetOffsets() {
        try (Admin kafka =
                Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, Stack.KAFKA))) {
            List<String> groups =
                    kafka.listGroups().all().get().stream()
                            .map(GroupListing::groupId)
                            .filter(group -> group.startsWith(GROUP_PREFIX))
                            .toList();
            if (groups.isEmpty()) {
                throw new IllegalStateException("no " + GROUP_PREFIX + "* consumer group");
            }
            kafka.deleteConsumerGroups(groups).all().get();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
