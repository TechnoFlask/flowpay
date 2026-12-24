package io.github.technoflask.flowpay.wallet.wallet.config;

import io.github.technoflask.flowpay.wallet.wallet.domain.HandleGenerator;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class HandleGeneratorConfiguration {

    /**
     * Word lists from {@code handles/*.txt}, one word per line. SecureRandom so that Handles cannot
     * be predicted from one another; fails startup if a list breaks the word rules.
     */
    @Bean
    HandleGenerator handleGenerator() {
        return new HandleGenerator(
                words("handles/adjectives.txt"), words("handles/nouns.txt"), new SecureRandom());
    }

    static List<String> words(String resource) {
        try (InputStream in =
                HandleGeneratorConfiguration.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Missing word list " + resource);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty())
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
