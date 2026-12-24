// No database and no events, so spring-app rather than spring-service.
plugins {
    id("spring-app")
}

dependencies {
    implementation(platform(libs.spring.cloud.bom))
    // The servlet gateway, like every other service here, not the reactive one.
    implementation("org.springframework.cloud:spring-cloud-starter-gateway-server-webmvc")
    // Browser login through Keycloak.
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")

    // Rate limits: the token buckets, and the map that forgets the unused ones.
    implementation(libs.bucket4j)
    implementation("com.github.ben-manes.caffeine:caffeine")

    // A circuit breaker per service. Not Spring Cloud's, which adds a thread and a timeout.
    implementation(libs.resilience4j.spring.boot)

    // Stands in for the services behind the gateway.
    testImplementation(libs.wiremock.standalone)
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
}
