plugins {
    id("spring-service")
}

dependencies {
    // The Inbox API tests call it through MockMvc with jwt() tokens.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
}
