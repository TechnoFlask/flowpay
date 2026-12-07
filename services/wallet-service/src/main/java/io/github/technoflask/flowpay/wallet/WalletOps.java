package io.github.technoflask.flowpay.wallet;

import io.github.technoflask.flowpay.platform.authz.Ops;
import io.github.technoflask.flowpay.platform.authz.StaffGate;
import io.github.technoflask.flowpay.platform.authz.StaffRole;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * wallet's ops endpoints live under {@value Ops#PATH_PREFIX}; the platform's edge gate refuses a
 * non-ops caller there with wallet's code, the same one its ops policies answer (ADR-0010).
 */
@Configuration(proxyBeanMethods = false)
public class WalletOps {

    @Bean
    StaffGate opsGate() {
        return new StaffGate(StaffRole.OPS, Ops.WALLET_DENIED);
    }
}
