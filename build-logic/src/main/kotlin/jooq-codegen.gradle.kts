plugins {
    java
}

// kyc-service -> kyc: the service's database, role prefix and base package.
val serviceName = project.name.removeSuffix("-service")

val jooqCodegen =
    tasks.register<JooqCodegen>("jooqCodegen") {
        description = "Generates jOOQ classes from the Flyway migrations."
        group = "build"
        migrations.from(layout.projectDirectory.dir("src/main/resources/db/migration"))
        // Keep in step with the postgres image in infra/compose.yaml.
        postgresImage = "postgres:18.6-alpine"
        // Mirrors infra/postgres/init/10-service-databases.sh.
        databaseName = serviceName
        roles = listOf("${serviceName}_app", "${serviceName}_debezium")
        packageName = "io.github.technoflask.flowpay.$serviceName.jooq"
        outputDirectory = layout.buildDirectory.dir("generated-sources/jooq")
    }

sourceSets.main {
    java.srcDir(jooqCodegen)
}

dependencies {
    implementation("org.jooq:jooq")
}
