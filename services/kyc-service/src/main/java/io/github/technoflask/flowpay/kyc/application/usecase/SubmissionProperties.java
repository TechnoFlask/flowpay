package io.github.technoflask.flowpay.kyc.application.usecase;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The refusal rules' settings (D1), from {@code flowpay.kyc.submission}. The defaults are in {@code
 * application.yml}; {@link io.github.technoflask.flowpay.kyc.application.domain.SubmissionRules}
 * checks them at startup.
 *
 * @param reviewCap rejections that make a Customer Review Required
 * @param cooldowns the wait after the 1st, 2nd, ... rejection; the last step repeats
 */
@ConfigurationProperties("flowpay.kyc.submission")
public record SubmissionProperties(int reviewCap, List<Duration> cooldowns) {}
