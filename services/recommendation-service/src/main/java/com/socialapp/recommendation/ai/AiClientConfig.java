package com.socialapp.recommendation.ai;

import org.springframework.boot.web.client.ClientHttpRequestFactories;
import org.springframework.boot.web.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/** The HTTP client the vendor adapters share. Timeouts guarantee a stuck vendor cannot hang a request. */
@Configuration
class AiClientConfig {

    @Bean
    RestClient aiRestClient(RestClient.Builder builder, AiProperties properties) {
        ClientHttpRequestFactorySettings settings = ClientHttpRequestFactorySettings.DEFAULTS
                .withConnectTimeout(properties.connectTimeout())
                .withReadTimeout(properties.readTimeout());
        return builder.requestFactory(ClientHttpRequestFactories.get(settings)).build();
    }
}
