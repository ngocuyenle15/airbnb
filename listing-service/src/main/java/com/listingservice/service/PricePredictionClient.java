package com.listingservice.service;

import com.listingservice.dto.request.PricePredictionModelRequest;
import com.listingservice.dto.response.PriceSuggestionResponse;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;

@Component
@Slf4j
public class PricePredictionClient {

    private final RestClient restClient;

    public PricePredictionClient(
            @Value("${clients.prediction-service.base-url:http://localhost:8088}") String baseUrl,
            @Value("${clients.prediction-service.connect-timeout-ms:2000}") int connectTimeoutMs,
            @Value("${clients.prediction-service.read-timeout-ms:5000}") int readTimeoutMs) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    public PriceSuggestionResponse predict(PricePredictionModelRequest request) {
        try {
            PriceSuggestionResponse response = restClient.post()
                    .uri("/internal/v1/predict")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(PriceSuggestionResponse.class);

            if (response == null || response.getSuggestedPrice() == null) {
                log.warn("Price prediction service returned empty response");
                throw new AppException(ErrorCode.PRICE_PREDICTION_UNAVAILABLE);
            }
            return response;
        } catch (AppException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("Price prediction service call failed: {}", ex.getMessage());
            throw new AppException(ErrorCode.PRICE_PREDICTION_UNAVAILABLE);
        }
    }
}
