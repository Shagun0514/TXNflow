package com.txnflow.risk;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.HttpServerErrorException;

@Component
public class HttpRiskScoringClient implements RiskScoringClient {
    private final RestTemplate restTemplate;
    private final String endpoint;

    public HttpRiskScoringClient(RestTemplate riskRestTemplate,
                                 @Value("${txnflow.risk.url:http://localhost:8000}") String baseUrl) {
        this.restTemplate = riskRestTemplate;
        this.endpoint = baseUrl.replaceAll("/$", "") + "/api/v1/risk/score";
    }

    @Override
    public RiskScoreResponse assess(RiskScoreRequest request) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            RiskScoreResponse response = restTemplate.postForObject(endpoint,
                    new HttpEntity<>(request, headers), RiskScoreResponse.class);
            if (response == null) throw new RiskServiceUnavailableException();
            return response;
        } catch (ResourceAccessException | HttpServerErrorException failure) {
            throw new RiskServiceUnavailableException();
        } catch (RuntimeException malformedOrRejected) {
            throw new InvalidRiskResponseException();
        }
    }
}
