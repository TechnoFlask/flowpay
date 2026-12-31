package io.github.technoflask.flowpay.gateway.limits;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** The size of each {@link Limit}. All are required: a missing one is 0, and stops the startup. */
@ConfigurationProperties("flowpay.gateway.requests-per-minute")
record RequestsPerMinute(
        int transfers,
        int topUps,
        int otherWrites,
        int reads,
        int withoutLogin,
        int loggedOutMe,
        int stripeWebhooks) {

    /** What is limited. A caller has a separate count for each. */
    enum Limit {
        // Per Customer
        TRANSFERS,
        TOP_UPS,
        OTHER_WRITES,
        READS,
        // Per network address
        WITHOUT_LOGIN,
        LOGGED_OUT_ME,
        STRIPE_WEBHOOKS
    }

    RequestsPerMinute {
        requirePositive("transfers", transfers);
        requirePositive("top-ups", topUps);
        requirePositive("other-writes", otherWrites);
        requirePositive("reads", reads);
        requirePositive("without-login", withoutLogin);
        requirePositive("logged-out-me", loggedOutMe);
        requirePositive("stripe-webhooks", stripeWebhooks);
    }

    int of(Limit limit) {
        return switch (limit) {
            case TRANSFERS -> transfers;
            case TOP_UPS -> topUps;
            case OTHER_WRITES -> otherWrites;
            case READS -> reads;
            case WITHOUT_LOGIN -> withoutLogin;
            case LOGGED_OUT_ME -> loggedOutMe;
            case STRIPE_WEBHOOKS -> stripeWebhooks;
        };
    }

    private static void requirePositive(String name, int value) {
        if (value <= 0) {
            throw new IllegalArgumentException(
                    "flowpay.gateway.requests-per-minute." + name + " must be above 0");
        }
    }
}
