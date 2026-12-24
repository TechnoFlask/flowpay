import java.io.File
import javax.sql.DataSource
import org.flywaydb.core.Flyway
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.SkipWhenEmpty
import org.gradle.api.tasks.TaskAction
import org.jooq.codegen.GenerationTool
import org.jooq.meta.jaxb.Configuration
import org.jooq.meta.jaxb.Database
import org.jooq.meta.jaxb.ForcedType
import org.jooq.meta.jaxb.Generator
import org.jooq.meta.jaxb.Target
import org.postgresql.ds.PGSimpleDataSource
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * Applies a service's Flyway migrations to a throwaway Postgres and generates jOOQ classes from the
 * resulting schema, so domains, constraints and constraint names are the real ones (ADR-0007,
 * ADR-0008). Cached on the migration files: unchanged migrations do not start a container.
 */
@CacheableTask
abstract class JooqCodegen : DefaultTask() {

    @get:InputFiles
    @get:SkipWhenEmpty
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val migrations: ConfigurableFileCollection

    @get:Input abstract val postgresImage: Property<String>

    @get:Input abstract val databaseName: Property<String>

    /** Roles the migrations grant to; they exist in the real database, so they must exist here. */
    @get:Input abstract val roles: ListProperty<String>

    @get:Input abstract val packageName: Property<String>

    /**
     * Text columns stored by enum name, mapped to the Java enum: a column regex (as jOOQ matches
     * it, e.g. `kyc_application\.status`) to the enum's class name. The enum is the service's own
     * class, compiled with the generated code.
     */
    @get:Input abstract val enumColumns: MapProperty<String, String>

    /**
     * Columns mapped to a value type that is not an enum: a column regex to the value type's class
     * name. Each value type needs a jOOQ converter in [converters].
     */
    @get:Input abstract val valueColumns: MapProperty<String, String>

    /** A value type's class name to its jOOQ `Converter` class, both the service's own. */
    @get:Input abstract val converters: MapProperty<String, String>

    /**
     * Every `timestamptz` column as `java.time.Instant` instead of `OffsetDateTime`.
     * Opt-in per service until each one's walkthrough switches it on.
     */
    @get:Input abstract val instantTimestamps: Property<Boolean>

    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    init {
        instantTimestamps.convention(false)
    }

    @TaskAction
    fun generate() {
        val output = outputDirectory.get().asFile
        output.deleteRecursively()

        // Flyway, jOOQ and Testcontainers look up drivers and plugins through the context class
        // loader, which inside the Gradle daemon is not the one that loaded this plugin.
        val thread = Thread.currentThread()
        val previous = thread.contextClassLoader
        thread.contextClassLoader = javaClass.classLoader
        try {
            PostgreSQLContainer(postgresImage.get()).withDatabaseName(databaseName.get()).use { db ->
                db.start()
                // A DataSource, not DriverManager: DriverManager only hands out drivers visible to
                // the caller's class loader, and a reused daemon keeps the previous build's driver.
                val dataSource =
                    PGSimpleDataSource().apply {
                        setUrl(db.jdbcUrl)
                        user = db.username
                        password = db.password
                    }
                createRoles(dataSource)
                migrate(dataSource)
                generateClasses(dataSource, output)
            }
        } finally {
            thread.contextClassLoader = previous
        }
    }

    private fun createRoles(dataSource: DataSource) {
        dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                roles.get().forEach { statement.execute("CREATE ROLE \"$it\" NOLOGIN") }
            }
        }
    }

    private fun migrate(dataSource: DataSource) {
        Flyway.configure(javaClass.classLoader)
            .dataSource(dataSource)
            .locations(*migrations.files.map { "filesystem:${it.absolutePath}" }.toTypedArray())
            .load()
            .migrate()
    }

    private fun generateClasses(dataSource: DataSource, output: File) {
        val configuration =
            Configuration()
                .withGenerator(
                    Generator()
                        .withDatabase(
                            Database()
                                .withName("org.jooq.meta.postgres.PostgresDatabase")
                                .withInputSchema("public")
                                .withExcludes("flyway_schema_history")
                                .withForcedTypes(forcedTypes())
                        )
                        .withTarget(
                            Target()
                                .withPackageName(packageName.get())
                                .withDirectory(output.absolutePath)
                        )
                )
        dataSource.connection.use { connection ->
            GenerationTool().apply { setConnection(connection) }.run(configuration)
        }
    }

    private fun forcedTypes(): List<ForcedType> {
        val enums =
            enumColumns.get().map { (column, enumClass) ->
                ForcedType()
                    .withUserType(enumClass)
                    .withEnumConverter(true)
                    .withIncludeExpression(column)
            }
        val instants =
            if (instantTimestamps.get()) {
                listOf(
                    ForcedType()
                        .withName("INSTANT")
                        .withIncludeTypes("(?i:timestamp\\ with\\ time\\ zone)")
                )
            } else {
                emptyList()
            }
        val values =
            valueColumns.get().map { (column, valueClass) ->
                val converter =
                    converters.get()[valueClass]
                        ?: error("valueColumns maps $column to $valueClass, which has no converter")
                ForcedType()
                    .withUserType(valueClass)
                    .withConverter(converter)
                    .withIncludeExpression(column)
            }
        // Every interval as a Duration; the converter refuses years and months.
        val intervals =
            listOf(
                ForcedType()
                    .withUserType("java.time.Duration")
                    .withConverter("io.github.technoflask.flowpay.platform.jooq.IntervalToDuration")
                    .withIncludeTypes("(?i:interval.*)")
            )
        return enums + values + instants + intervals
    }
}
