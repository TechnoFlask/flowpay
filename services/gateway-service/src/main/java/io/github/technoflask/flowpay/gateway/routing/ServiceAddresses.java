package io.github.technoflask.flowpay.gateway.routing;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where each service listens. All are required: a missing one stops the gateway at startup. */
@ConfigurationProperties("flowpay.gateway.services")
record ServiceAddresses(URI kyc, URI wallet, URI notification, URI payment, URI reporting) {

    ServiceAddresses {
        requireSet("kyc", kyc);
        requireSet("wallet", wallet);
        requireSet("notification", notification);
        requireSet("payment", payment);
        requireSet("reporting", reporting);
    }

    private static void requireSet(String service, URI address) {
        if (address == null) {
            throw new IllegalArgumentException("flowpay.gateway.services." + service + " is unset");
        }
    }
}
