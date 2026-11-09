import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

/**
 * A lock with no state: registered with `maxParallelUsages = 1`, it lets one test task that starts
 * containers run at a time. Each service's test JVM starts its own Postgres and Kafka; started
 * together on a few-core CI runner, one of them can miss its startup wait and fail every test in
 * the module. Compilation and the other tasks stay parallel.
 */
abstract class TestcontainersSlot : BuildService<BuildServiceParameters.None>
