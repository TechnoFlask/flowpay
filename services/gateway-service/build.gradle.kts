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

    // Stands in for the services behind the gateway.
    testImplementation(libs.wiremock.standalone)
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
}
