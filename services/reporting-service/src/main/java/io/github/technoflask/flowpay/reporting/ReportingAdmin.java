package io.github.technoflask.flowpay.reporting;

import io.github.technoflask.flowpay.platform.authz.Admin;
import io.github.technoflask.flowpay.platform.authz.StaffGate;
import io.github.technoflask.flowpay.platform.authz.StaffRole;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * reporting's admin endpoints live under {@value Admin#PATH_PREFIX}; the platform's edge gate
 * refuses a non-admin caller there with reporting's code, the same one its admin policies answer
 * (ADR-0010).
 */
@Configuration(proxyBeanMethods = false)
public class ReportingAdmin {

    @Bean
    StaffGate adminGate() {
        return new StaffGate(StaffRole.ADMIN, Admin.REPORTING_DENIED);
    }
}
