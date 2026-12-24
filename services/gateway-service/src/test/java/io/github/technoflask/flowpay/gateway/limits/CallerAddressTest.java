package io.github.technoflask.flowpay.gateway.limits;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CallerAddressTest {

    @Test
    void everyIpv4AddressIsItsOwnCaller() {
        assertThat(CallerAddress.of("203.0.113.7")).isNotEqualTo(CallerAddress.of("203.0.113.8"));
    }

    @Test
    void ipv6AddressesInOneNetworkAreOneCaller() {
        assertThat(CallerAddress.of("2001:db8:1:2::1"))
                .isEqualTo(CallerAddress.of("2001:db8:1:2:ffff:ffff:ffff:ffff"))
                .isNotEqualTo(CallerAddress.of("2001:db8:1:3::1"));
    }

    @Test
    void anIpv4AddressWrittenAsIpv6IsTheSameCaller() {
        assertThat(CallerAddress.of("::ffff:203.0.113.7"))
                .isEqualTo(CallerAddress.of("203.0.113.7"));
    }
}
