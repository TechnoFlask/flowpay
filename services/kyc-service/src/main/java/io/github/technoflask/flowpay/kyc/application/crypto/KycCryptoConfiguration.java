package io.github.technoflask.flowpay.kyc.application.crypto;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Builds the cipher and the PAN fingerprint from {@code flowpay.kyc.crypto}, failing startup on a
 * bad keyset.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KycCryptoProperties.class)
public class KycCryptoConfiguration {

    @Bean
    EvidenceCipher evidenceCipher(KycCryptoProperties properties) {
        return EvidenceCipher.from(properties.evidenceKeyset());
    }

    @Bean
    PanHmac panHmac(KycCryptoProperties properties) {
        return PanHmac.from(properties.panKeyset());
    }
}
