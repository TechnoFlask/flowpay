package io.github.technoflask.flowpay.gateway.limits;

/** What is limited. A caller has a separate count for each. */
enum Limit {
    // Per Customer
    TRANSFERS,
    TOP_UPS,
    OTHER_WRITES,
    READS,
    // Per network address
    WITHOUT_LOGIN,
    STRIPE_WEBHOOKS
}
