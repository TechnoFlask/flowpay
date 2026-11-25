package io.github.technoflask.flowpay.payment;

import io.github.technoflask.flowpay.platform.authz.Ops;
import io.github.technoflask.flowpay.platform.authz.OpsGate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * payment's ops endpoints live under {@value Ops#PATH_PREFIX}; the platform's edge gate refuses a
 * non-ops caller there with payment's code, the same one its ops policies answer (ADR-0010).
 */
@Configuration(proxyBeanMethods = false)
public class PaymentOps {

    @Bean
    OpsGate opsGate() {
        return new OpsGate(Ops.PAYMENT_DENIED);
    }
}
