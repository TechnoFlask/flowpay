package io.github.technoflask.flowpay.gateway.limits;

import static io.github.technoflask.flowpay.gateway.limits.LimitByAddress.countedAs;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LimitByAddressTest {

    @Test
    void everyIpv4AddressIsItsOwnCaller() {
        assertThat(countedAs("203.0.113.7")).isNotEqualTo(countedAs("203.0.113.8"));
    }

    @Test
    void ipv6AddressesInOneNetworkAreOneCaller() {
        assertThat(countedAs("2001:db8:1:2::1"))
                .isEqualTo(countedAs("2001:db8:1:2:ffff:ffff:ffff:ffff"))
                .isNotEqualTo(countedAs("2001:db8:1:3::1"));
    }

    @Test
    void anIpv4AddressWrittenAsIpv6IsTheSameCaller() {
        assertThat(countedAs("::ffff:203.0.113.7")).isEqualTo(countedAs("203.0.113.7"));
    }
}
