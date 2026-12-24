package io.github.technoflask.flowpay.gateway.limits;

import jakarta.servlet.http.HttpServletRequest;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Who a request is counted as when we only know its network address. That is the connection's own
 * address, never a header's: anyone can write an {@code X-Forwarded-For}.
 *
 * <p>An IPv6 address counts as its first 64 bits. One home or server usually gets all the addresses
 * behind them, and could otherwise use a new one for every request.
 */
final class CallerAddress {

    private static final int IPV6_NETWORK_BYTES = 8;

    private CallerAddress() {}

    static String of(HttpServletRequest request) {
        return of(request.getRemoteAddr());
    }

    static String of(String address) {
        try {
            // Always digits, never a name, so nothing is looked up.
            InetAddress parsed = InetAddress.getByName(address);
            return parsed instanceof Inet6Address
                    ? HexFormat.of()
                            .formatHex(Arrays.copyOf(parsed.getAddress(), IPV6_NETWORK_BYTES))
                    : parsed.getHostAddress();
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Not a network address", e);
        }
    }
}
