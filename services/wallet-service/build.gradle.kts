plugins {
    id("spring-service")
}

dependencies {
    // Consumes events with @KafkaListener (ADR-0002, ADR-0011); libs:platform's event
    // consumers switch on with it.
    implementation("org.springframework.boot:spring-boot-starter-kafka")

    implementation(project(":libs:money"))

    // ADR-0013: wallet-service runs its own Temporal worker for the activities payment-service's
    // top-up workflow calls (contracts.activities.wallet).
    implementation(libs.temporal.spring.boot.starter)
    implementation(libs.temporal.opentracing)
    implementation(libs.opentelemetry.opentracing.shim)

    // WalletAcceptanceTest drives GET /v1/wallets/me through MockMvc.
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-micrometer-tracing-test")
    // Temporal's in-process test server (src/test/resources/config/application.yml).
    testImplementation(libs.temporal.testing)
}

// jOOQ maps the enum columns, the Limit Tier names and the times itself.
tasks.named<JooqCodegen>("jooqCodegen") {
    val wallet = "io.github.technoflask.flowpay.wallet"
    // Every table's currency column, as libs:money's enum.
    enumColumns.put(".*\\.currency", "io.github.technoflask.flowpay.money.Currency")
    enumColumns.put("wallet\\.status", "$wallet.wallet.domain.WalletStatus")
    enumColumns.put("ledger_account\\.kind", "$wallet.ledger.domain.LedgerAccountKind")
    enumColumns.put("ledger_discrepancy\\.kind", "$wallet.ledger.domain.LedgerDiscrepancyKind")
    enumColumns.put("funding\\.status", "$wallet.funding.domain.FundingStatus")
    enumColumns.put("funding\\.decline_reason", "$wallet.funding.domain.FundingDeclineReason")
    enumColumns.put("transfer\\.status", "$wallet.transfer.domain.TransferStatus")
    enumColumns.put("transfer\\.decline_reason", "$wallet.transfer.domain.TransferDeclineReason")
    enumColumns.put("dispute_hold\\.status", "$wallet.dispute.domain.DisputeHoldStatus")
    val tierName = "$wallet.limit.domain.LimitTierName"
    valueColumns.put("wallet\\.limit_tier|limit_tier\\.tier", tierName)
    converters.put(tierName, "$wallet.persistence.LimitTierNameConverter")
    instantTimestamps = true
}
