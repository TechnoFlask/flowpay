package io.github.technoflask.flowpay.kyc.application.usecase;

import io.github.technoflask.flowpay.kyc.application.domain.CooldownSchedule;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionRules;
import io.github.technoflask.flowpay.platform.schedule.FixedDelaySchedule;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({
    SubmissionProperties.class,
    VerifyWaitingKycApplications.Settings.class
})
class KycUseCaseConfiguration {

    /** Tests switch it off and run the job themselves: they share one database. */
    @Bean
    @ConditionalOnProperty("flowpay.kyc.waiting-applications.scheduled")
    FixedDelaySchedule waitingApplicationsSchedule(
            VerifyWaitingKycApplications job, VerifyWaitingKycApplications.Settings settings) {
        return new FixedDelaySchedule(
                "waiting-kyc-applications", job::verifyAll, settings.checkInterval());
    }

    /** Fails startup if the settings are missing or inconsistent. */
    @Bean
    SubmissionRules submissionRules(SubmissionProperties properties) {
        if (properties.cooldowns() == null) {
            throw new IllegalStateException("flowpay.kyc.submission.cooldowns is required");
        }
        return new SubmissionRules(
                properties.reviewCap(), new CooldownSchedule(properties.cooldowns()));
    }
}
