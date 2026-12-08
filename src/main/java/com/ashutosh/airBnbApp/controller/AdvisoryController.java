package com.ashutosh.airBnbApp.controller;

import com.ashutosh.airBnbApp.intelligence.IntelligenceClient;
import com.ashutosh.airBnbApp.intelligence.PriceSuggestionRequest;
import com.ashutosh.airBnbApp.intelligence.PriceSuggestionResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/admin/advisory")
@RequiredArgsConstructor
public class AdvisoryController {
    private final IntelligenceClient intelligenceClient;

    @PostMapping("/price-suggestion")
    public PriceSuggestionResponse suggestPrice(@Valid @RequestBody PriceSuggestionRequest request) {
        try {
            return intelligenceClient.suggestPrice(request);
        } catch (com.ashutosh.airBnbApp.intelligence.IntelligenceUnavailableException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Advisory service is unavailable");
        } catch (org.springframework.web.client.RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Advisory service request failed");
        }
    }
}
