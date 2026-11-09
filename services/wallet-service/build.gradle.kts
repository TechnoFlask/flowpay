plugins {
    id("spring-service")
}

dependencies {
    // WalletAcceptanceTest drives GET /v1/wallets/me through MockMvc.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
}
