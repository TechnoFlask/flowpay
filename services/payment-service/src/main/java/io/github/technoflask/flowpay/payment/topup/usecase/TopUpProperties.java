package io.github.technoflask.flowpay.payment.topup.usecase;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param startWait how long {@code POST /v1/top-ups} waits for the workflow's {@code client_secret}
 *     or refusal before answering 202 (S-19.1). Covers Open Funding and one Stripe call.
 */
@ConfigurationProperties("flowpay.top-ups")
public record TopUpProperties(@DefaultValue("10s") Duration startWait) {}
