plugins {
    id("spring-service")
}

dependencies {
    implementation(project(":libs:money"))

    // WalletAcceptanceTest drives GET /v1/wallets/me through MockMvc.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
}
