plugins {
    id("java-conventions")
}

// The end-to-end test (#56, S-25.4): the whole stack in containers, Stripe faked at HTTP by
// WireMock. Not part of `build`: it needs Docker and several GB of memory, so it runs as its own
// task, `./gradlew :e2e:e2eTest`, in its own CI job.

dependencies {
    testImplementation("tools.jackson.core:jackson-databind")
    testImplementation("org.awaitility:awaitility")
    // The rebuild test deletes reporting-service's consumer groups, as an operator would (#70).
    testImplementation("org.apache.kafka:kafka-clients")
}

val services =
    listOf(
        "kyc-service",
        "wallet-service",
        "notification-service",
        "payment-service",
        "reporting-service",
        "gateway-service",
    )

tasks.named<Test>("test") {
    // The default test task would run with `build`; e2eTest is the only way in.
    enabled = false
}

val e2eTest by tasks.registering(Test::class) {
    description = "Runs the end-to-end test against the whole stack in Docker."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform()
    // The images are built from each service's boot jar (Dockerfile).
    dependsOn(services.map { ":services:$it:bootJar" })
    systemProperty("flowpay.repo-dir", rootDir.absolutePath)
    // -Pe2eKeep=true leaves the stack up afterwards, for its logs (CI) or a look around.
    systemProperty("flowpay.e2e.keep", providers.gradleProperty("e2eKeep").getOrElse("false"))
    // Containers start once per run; the stack is never up to date.
    outputs.upToDateWhen { false }
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = false
    }
}
