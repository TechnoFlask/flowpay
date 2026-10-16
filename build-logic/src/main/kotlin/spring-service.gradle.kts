plugins {
    id("java-conventions")
    id("org.springframework.boot")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-actuator")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
}

// Only the executable boot jar is built, so the Dockerfile has exactly one jar to pick up.
tasks.named<Jar>("jar") {
    enabled = false
}
