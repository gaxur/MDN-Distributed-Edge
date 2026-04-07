package com.example.order.client;

import com.example.order.model.ProductDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/**
 * Low-level HTTP client for the product-service.
 * Uses Java's built-in HttpClient (no Feign dependency needed).
 * 
 * NOTE: Resilience4j decorators are applied at the SERVICE layer,
 *       not here. This class only performs the raw HTTP call.
 */
@Component
public class ProductHttpClient {

    private static final Logger log = LoggerFactory.getLogger(ProductHttpClient.class);

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String productServiceBaseUrl;

    public ProductHttpClient(
        @Value("${product-service.base-url:http://localhost:8081}") String baseUrl,
        ObjectMapper objectMapper
    ) {
        this.productServiceBaseUrl = baseUrl;
        this.objectMapper = objectMapper;
        // Raw HTTP client — intentionally NO timeout here.
        // Timeout is handled by Resilience4j TimeLimiter.
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();
    }

    public ProductDTO findById(String id) {
        try {
            log.debug("HTTP GET {}/products/{}", productServiceBaseUrl, id);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(productServiceBaseUrl + "/products/" + id))
                .GET()
                .build();

            HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                throw new RuntimeException("Product service returned HTTP " + response.statusCode());
            }

            return objectMapper.readValue(response.body(), ProductDTO.class);

        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Failed to call product service: " + e.getMessage(), e);
        }
    }

    public List<ProductDTO> findAll() {
        try {
            log.debug("HTTP GET {}/products", productServiceBaseUrl);
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(productServiceBaseUrl + "/products"))
                .GET()
                .build();

            HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                throw new RuntimeException("Product service returned HTTP " + response.statusCode());
            }

            ProductDTO[] products = objectMapper.readValue(response.body(), ProductDTO[].class);
            return Arrays.asList(products);

        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("Failed to call product service: " + e.getMessage(), e);
        }
    }
}
