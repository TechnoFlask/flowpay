package io.github.technoflask.flowpay.payment.topup.workflow;

import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Builds the {@link PaymentWindow} from configuration, refusing to start on a bad value. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PaymentWindowConfiguration.Properties.class)
@Slf4j
class PaymentWindowConfiguration {

    /** The profiles where a window under {@link PaymentWindow#DEFAULT} is allowed. */
    static final Profiles SHORT_WINDOW_PROFILES = Profiles.of("local | e2e");

    @Bean
    PaymentWindow paymentWindow(Properties properties, Environment environment) {
        PaymentWindow window =
                PaymentWindow.checked(
                        properties.paymentWindow(),
                        environment.acceptsProfiles(SHORT_WINDOW_PROFILES));
        log.info("Top-ups get a payment window of {}", window.value());
        return window;
    }

    /**
     * @param paymentWindow how long a Customer has to pay; never set by a request (S-25.5)
     */
    @ConfigurationProperties("flowpay.top-ups")
    record Properties(@DefaultValue("5m") Duration paymentWindow) {}
}
