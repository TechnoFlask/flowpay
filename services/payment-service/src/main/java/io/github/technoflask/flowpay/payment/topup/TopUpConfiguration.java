package io.github.technoflask.flowpay.payment.topup;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TopUpProperties.class)
class TopUpConfiguration {}
