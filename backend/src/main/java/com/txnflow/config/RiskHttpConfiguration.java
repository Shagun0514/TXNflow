package com.txnflow.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

@Configuration
public class RiskHttpConfiguration {
    @Bean
    public RestTemplate riskRestTemplate(RestTemplateBuilder builder,
            @Value("${txnflow.risk.connect-timeout:PT0.5S}") Duration connectTimeout,
            @Value("${txnflow.risk.read-timeout:PT2S}") Duration readTimeout) {
        return builder.connectTimeout(connectTimeout).readTimeout(readTimeout).build();
    }
}
