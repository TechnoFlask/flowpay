plugins {
    `kotlin-dsl`
}

dependencies {
    // Boot's BOM also pins the codegen toolchain, so codegen runs the same jOOQ,
    // Flyway and driver versions the services run with.
    implementation(platform(libs.spring.boot.bom))

    implementation(libs.spring.boot.gradle.plugin)
    implementation(libs.spotless.gradle.plugin)
    implementation(libs.errorprone.gradle.plugin)

    implementation("org.jooq:jooq-codegen")
    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql")
    implementation("org.testcontainers:testcontainers-postgresql")
}
