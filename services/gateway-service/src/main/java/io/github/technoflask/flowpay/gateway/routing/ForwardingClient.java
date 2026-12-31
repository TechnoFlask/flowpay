package io.github.technoflask.flowpay.gateway.routing;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.JdkClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.autoconfigure.ClientHttpRequestFactoryBuilderCustomizer;
import org.springframework.cloud.gateway.server.mvc.config.GatewayMvcProperties;
import org.springframework.cloud.gateway.server.mvc.filter.HttpHeadersFilter.RequestHttpHeadersFilter;
import org.springframework.cloud.gateway.server.mvc.filter.HttpHeadersFilter.ResponseHttpHeadersFilter;
import org.springframework.cloud.gateway.server.mvc.handler.ProxyExchangeHandlerFunction;
import org.springframework.cloud.gateway.server.mvc.handler.RestClientProxyExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/** The HTTP clients requests are forwarded with. Their timeouts are in {@code application.yml}. */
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

    /**
     * For the event stream alone. The read timeout covers a whole answer, not each part of it, so
     * the usual one would cut every stream after 15 seconds, however busy.
     *
     * <p>Not a candidate by default, so every other route keeps the usual client.
     */
    @Bean(defaultCandidate = false)
    ProxyExchangeHandlerFunction eventStreamForwarding(
            ClientHttpRequestFactoryBuilder<?> clients,
            HttpClientSettings settings,
            @Value("${flowpay.gateway.event-stream-timeout}") Duration timeout,
            GatewayMvcProperties properties,
            ObjectProvider<RequestHttpHeadersFilter> requestHeaders,
            ObjectProvider<ResponseHttpHeadersFilter> responseHeaders) {
        RestClient client =
                RestClient.builder()
                        .requestFactory(clients.build(settings.withReadTimeout(timeout)))
                        .build();
        return new ProxyExchangeHandlerFunction(
                new RestClientProxyExchange(client, properties), requestHeaders, responseHeaders);
    }
}
