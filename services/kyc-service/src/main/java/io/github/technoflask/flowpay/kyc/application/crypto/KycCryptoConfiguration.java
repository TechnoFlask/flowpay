package io.github.technoflask.flowpay.kyc.application.crypto;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Builds the cipher and the HMAC from {@code flowpay.kyc.crypto}, failing startup on a bad key. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KycCryptoProperties.class)
public class KycCryptoConfiguration {

    @Bean
    EvidenceCipher evidenceCipher(KycCryptoProperties properties) {
        return EvidenceCipher.from(properties.encryption());
    }

    @Bean
    PanHmac panHmac(KycCryptoProperties properties) {
        return PanHmac.from(properties.hmac());
    }
}
