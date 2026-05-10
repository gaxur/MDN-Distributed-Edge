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
 * ProductHttpClient — Low-level HTTP client for product-service REST API.
 *
 * This class handles the RAW HTTP communication only.
 * It does NOT contain any resilience logic (circuit breakers, retries, timeouts).
 * 
 * The resilience logic is implemented in ProductService, which calls this client.
 * 
 * This separation of concerns allows us to keep the HTTP client simple and focused on making HTTP calls,
 * while the resilience logic can be easily tested and modified in the service layer.
 */

@Component
public class ProductHttpClient {

    private static final Logger log = LoggerFactory.getLogger(ProductHttpClient.class);

    // HTTP Client
    private final HttpClient httpClient;
    
    // JSON serialization/deserialization (read/write JSON)
    private final ObjectMapper objectMapper;
    
    // Base URL of product-service (injected from application.yml)
    private final String productServiceBaseUrl;

    
    /**
     * Initialize the HTTP client with base URL from Spring configuration.
     * 
     * @param baseUrl Base URL of product-service (e.g., "http://localhost:8081")
     *                Injected via @Value from application.yml
     *                Can be overridden via environment variables in Docker
     * @param objectMapper Jackson ObjectMapper for JSON parsing (Spring provides)
     */

    public ProductHttpClient(
        @Value("${product-service.base-url:http://localhost:8081}") String baseUrl,
        ObjectMapper objectMapper
    ) {
        this.productServiceBaseUrl = baseUrl;
        this.objectMapper = objectMapper;
        
        // Create HTTP client with minimal configuration
        // connectTimeout: 3 seconds for TCP handshake (fail fast on network issues)
        // Other timeouts (request timeout, socket timeout) handled by Resilience4j
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .build();
    }


    /**
     * Fetch a single product from product-service by its ID.
     *
     * @param id Product ID to fetch (e.g., "p1", "p2", "p3")
     * @return ProductDTO object containing product information
     * @throws RuntimeException if HTTP call fails for any reason
     *         (network error, non-200 status, JSON parse error, etc.)
     */

    public ProductDTO findById(String id) {
        try {
            // Log the HTTP call for debugging
            log.debug("HTTP GET {}/products/{}", productServiceBaseUrl, id);
            
            // Step 1: Build HTTP GET request
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(productServiceBaseUrl + "/products/" + id))
                .GET()
                .build();

            // Step 2: Send request and receive response
            // Uses blocking I/O (not async) because Resilience4j TimeLimiter
            // runs this entire method in a separate thread via supplyAsync()
            HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString());

            // Step 3: Check HTTP status code
            if (response.statusCode() != 200) {
                // If not 200 OK, something went wrong (404, 500, etc.)
                throw new RuntimeException("Product service returned HTTP " + response.statusCode());
            }

            // Step 4: Parse JSON response body into ProductDTO
            // Convert JSON string to ProductDTO object
            // If parsing fails, ObjectMapper throws exception
            ProductDTO product = objectMapper.readValue(response.body(), ProductDTO.class);
            
            log.debug("Successfully fetched product: id={}, name={}", product.id(), product.name());
            
            return product;

        } catch (RuntimeException e) {
            // Re-throw runtime exceptions as-is
            // (These are already wrapped in RuntimeException by catch block)
            throw e;
        } catch (Exception e) {
            // Wrap checked exceptions (InterruptedException, IOException, etc.) 
            // in RuntimeException so Resilience4j can handle them
            throw new RuntimeException("Failed to call product service: " + e.getMessage(), e);
        }
    }


    /**
     * Fetch the complete list of all products from product-service.
     *
     * @return List<ProductDTO> containing all products from the service
     * @throws RuntimeException if HTTP call fails for any reason
     */
    
    public List<ProductDTO> findAll() {
        try {
            // Log the HTTP call
            log.debug("HTTP GET {}/products (fetching all products)", productServiceBaseUrl);
            
            // Step 1: Build HTTP GET request to /products endpoint
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(productServiceBaseUrl + "/products"))
                .GET()
                .build();

            // Step 2: Send request and receive response
            HttpResponse<String> response = httpClient.send(request,
                HttpResponse.BodyHandlers.ofString());

            // Step 3: Check HTTP status code
            if (response.statusCode() != 200) {
                throw new RuntimeException("Product service returned HTTP " + response.statusCode());
            }

            // Step 4: Parse JSON array response into List<ProductDTO>
            // Response is an array: [{ ... }, { ... }, { ... }]
            // ObjectMapper.readValue(json, ProductDTO[].class) returns array
            // Convert to List for easier manipulation
            ProductDTO[] products = objectMapper.readValue(response.body(), ProductDTO[].class);
            List<ProductDTO> productList = Arrays.asList(products);
            
            log.debug("Successfully fetched {} products from service", productList.size());
            
            return productList;

        } catch (RuntimeException e) {
            // Re-throw runtime exceptions as-is
            throw e;
        } catch (Exception e) {
            // Wrap checked exceptions in RuntimeException
            throw new RuntimeException("Failed to call product service: " + e.getMessage(), e);
        }
    }
}
