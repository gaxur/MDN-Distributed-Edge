package com.example.order.config;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * ResilienceEventLogger — Observable monitoring of Resilience4j events.
 * 
 * This class registers event listeners on Resilience4j components
 * to log state transitions and important events.
 *
 * Without this logging: patterns work silently in the background
 * With this logging: you can see state machine transitions in real-time
 */

@Component
public class ResilienceEventLogger {

    private static final Logger log = LoggerFactory.getLogger(ResilienceEventLogger.class);

    // Dependencies

    /**
     * Registry for all CircuitBreaker instances in the application.
     * Injected by Spring, contains the "productService" circuit breaker.
     */
    private final CircuitBreakerRegistry circuitBreakerRegistry;
    
    /**
     * Registry for all Retry instances in the application.
     * Injected by Spring, contains the "productService" retry.
     */
    private final RetryRegistry retryRegistry;

    /**
     * Spring constructor injection.
     * Registries are autowired by Spring's Resilience4j auto-configuration.
     * 
     * @param circuitBreakerRegistry Registry of all CircuitBreaker instances
     * @param retryRegistry Registry of all Retry instances
     */

    public ResilienceEventLogger(
        CircuitBreakerRegistry circuitBreakerRegistry,
        RetryRegistry retryRegistry
    ) {
        this.circuitBreakerRegistry = circuitBreakerRegistry;
        this.retryRegistry = retryRegistry;
    }


    /**
     * @PostConstruct annotation: Called automatically after construction,
     * after all dependencies are injected, before the bean is used.
     *
     * This ensures event listeners are registered early in the application
     * lifecycle, so we don't miss any events.
     *
     */

    @PostConstruct
    public void registerListeners() {
        
        // Attach listeners to ALL existing circuit breakers (if any)
        circuitBreakerRegistry.getAllCircuitBreakers().forEach(this::attachCircuitBreakerListeners);
        
        // Also listen for NEW circuit breakers being registered dynamically
        // (Though in this demo, there's only one: "productService")
        circuitBreakerRegistry.getEventPublisher()
            .onEntryAdded(event -> attachCircuitBreakerListeners(event.getAddedEntry()));
        
        // Attach listeners to all existing retries
        retryRegistry.getAllRetries().forEach(this::attachRetryListeners);
        
        // Also listen for new retries being registered dynamically
        retryRegistry.getEventPublisher()
            .onEntryAdded(event -> attachRetryListeners(event.getAddedEntry()));

        log.info("Resilience4j event listeners registered successfully");
    }


    /**
     * Attach event listeners to a CircuitBreaker instance.
     *
     * @param cb CircuitBreaker instance to attach listeners to
     */

    private void attachCircuitBreakerListeners(CircuitBreaker cb) {
       
        /* STATE TRANSITION
         *
         * Fired when circuit breaker changes state
         * Examples: CLOSED → OPEN, OPEN → HALF_OPEN, HALF_OPEN → CLOSED
         * This is the most important event for understanding circuit behavior
         */
        cb.getEventPublisher()
            .onStateTransition(event -> log.warn(
                "⚡ CircuitBreaker [{}]: {} → {}",
                event.getCircuitBreakerName(),
                event.getStateTransition().getFromState(),
                event.getStateTransition().getToState()
            ));

        // ERROR RECORDED
        // Fired when a call fails and the failure is recorded in the metrics
        cb.getEventPublisher()
            .onError(event -> {
                // Get the CircuitBreaker instance to access metrics
                CircuitBreaker circuitBreaker = event.getCircuitBreakerName() != null ? cb : null;
                
                // Calculate current failure rate for observability
                double failureRate = circuitBreaker != null 
                    ? circuitBreaker.getMetrics().getFailureRate() 
                    : 0;
                
                log.warn(
                    "❌ CircuitBreaker [{}] error recorded (failure rate: {}%): {}",
                    event.getCircuitBreakerName(),
                    String.format("%.0f", failureRate),
                    event.getThrowable().getMessage()
                );
            });

        // SUCCESSFUL CALL
        // Fired when a call completes successfully
        // Shows execution time for debugging (e.g., if call is slower than expected)
        cb.getEventPublisher()
            .onSuccess(event -> log.debug(
                "✓  CircuitBreaker [{}] call succeeded in {}ms",
                event.getCircuitBreakerName(),
                event.getElapsedDuration().toMillis()
            ));

        // FAILS WHEN OPEN
        // Fired when circuit breaker is OPEN and rejects a call immediately
        // This is the "fast fail" behavior — prevents wasted resources
        cb.getEventPublisher()
            .onCallNotPermitted(event -> log.warn(
                "🚫 CircuitBreaker [{}] OPEN — call rejected immediately (fail-fast)",
                event.getCircuitBreakerName()
            ));
    }


    /**
     * Attach event listeners to a Retry instance.
     *
     * @param retry Retry instance to attach listeners to
     */

    private void attachRetryListeners(io.github.resilience4j.retry.Retry retry) {

        // RETRY ATTEMPT
        // Fired when a call fails and is being retried
        // Shows attempt number and error that triggered the retry
        retry.getEventPublisher()
            .onRetry(event -> log.warn(
                "🔄 Retry [{}] attempt #{} after error: {}",
                event.getName(),
                event.getNumberOfRetryAttempts(),
                event.getLastThrowable() != null 
                    ? event.getLastThrowable().getMessage() 
                    : "unknown"
            ));

        // RETRY SUCCESS
        // Fired when a call succeeds AFTER retry attempts
        // (Only logged if there were actual retry attempts — first attempt success is silent)
        retry.getEventPublisher()
            .onSuccess(event -> {
                // Only log if we actually retried (attempt #0 means first try, no retry)
                if (event.getNumberOfRetryAttempts() > 0) {
                    log.info("✅ Retry [{}] succeeded after {} attempt(s)",
                        event.getName(), 
                        event.getNumberOfRetryAttempts()
                    );
                }
            });

        // RETRY EXHAUSTED
        // Fired when all retry attempts have failed
        // Shows total number of attempts and the final error
        // This error then propagates up to CircuitBreaker to be counted
        retry.getEventPublisher()
            .onError(event -> log.error(
                "💀 Retry [{}] exhausted all {} attempts. Last error: {}",
                event.getName(),
                event.getNumberOfRetryAttempts(),
                event.getLastThrowable().getMessage()
            ));
    }
}
