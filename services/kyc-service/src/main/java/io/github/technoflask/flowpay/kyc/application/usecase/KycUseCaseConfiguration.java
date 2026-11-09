package io.github.technoflask.flowpay.kyc.application.usecase;

import io.github.technoflask.flowpay.kyc.application.domain.CooldownSchedule;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionRules;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SubmissionProperties.class)
class KycUseCaseConfiguration {

    /** Fails startup if the settings are missing or inconsistent. */
    @Bean
    SubmissionRules submissionRules(SubmissionProperties properties) {
        if (properties.cooldowns() == null) {
            throw new IllegalStateException("flowpay.kyc.submission.cooldowns is required");
        }
        return new SubmissionRules(
                properties.reviewCap(), new CooldownSchedule(properties.cooldowns()));
    }

    /** UTC; the use cases convert to India's date where it matters. Tests replace it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
