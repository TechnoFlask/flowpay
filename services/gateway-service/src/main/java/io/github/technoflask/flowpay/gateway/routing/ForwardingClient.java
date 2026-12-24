package io.github.technoflask.flowpay.gateway.routing;

import java.net.http.HttpClient;
import org.springframework.boot.http.client.JdkClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.autoconfigure.ClientHttpRequestFactoryBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The HTTP client requests are forwarded with. Its timeouts are in {@code application.yml}. */
@Configuration(proxyBeanMethods = false)
class ForwardingClient {

    /**
     * HTTP/1.1, which is what the services speak. The JDK's client otherwise offers every one of
     * them an upgrade to HTTP/2, and a server that accepts it can break a request with a body.
     */
    @Bean
    ClientHttpRequestFactoryBuilderCustomizer<JdkClientHttpRequestFactoryBuilder> http11() {
        return builder ->
                builder.withHttpClientCustomizer(
                        client -> client.version(HttpClient.Version.HTTP_1_1));
    }
}
