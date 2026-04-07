package com.example.order.config;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Registers event listeners on Resilience4j components.
 *
 * Logs state transitions and key events so students can observe
 * exactly when each pattern activates — educational purpose.
 */
@Component
public class ResilienceEventLogger {

    private static final Logger log = LoggerFactory.getLogger(ResilienceEventLogger.class);

    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final RetryRegistry retryRegistry;

    public ResilienceEventLogger(
        CircuitBreakerRegistry circuitBreakerRegistry,
        RetryRegistry retryRegistry
    ) {
        this.circuitBreakerRegistry = circuitBreakerRegistry;
        this.retryRegistry = retryRegistry;
    }

    @PostConstruct
    public void registerListeners() {
        // ── Circuit Breaker Events ─────────────────────────────────────────
        circuitBreakerRegistry.getAllCircuitBreakers().forEach(this::attachCircuitBreakerListeners);
        circuitBreakerRegistry.getEventPublisher()
            .onEntryAdded(event -> attachCircuitBreakerListeners(event.getAddedEntry()));

        // ── Retry Events ───────────────────────────────────────────────────
        retryRegistry.getAllRetries().forEach(this::attachRetryListeners);
        retryRegistry.getEventPublisher()
            .onEntryAdded(event -> attachRetryListeners(event.getAddedEntry()));

        log.info("✅ Resilience4j event listeners registered");
    }

    private void attachCircuitBreakerListeners(CircuitBreaker cb) {
        cb.getEventPublisher()
            .onStateTransition(event -> log.warn(
                "⚡ CircuitBreaker [{}]: {} → {}",
                event.getCircuitBreakerName(),
                event.getStateTransition().getFromState(),
                event.getStateTransition().getToState()
            ))
            .onError(event -> log.warn(
                "❌ CircuitBreaker [{}] error recorded (failure rate: {}%): {}",
                event.getCircuitBreakerName(),
                String.format("%.0f", event.getCircuitBreaker().getMetrics().getFailureRate()),
                event.getThrowable().getMessage()
            ))
            .onSuccess(event -> log.debug(
                "✓  CircuitBreaker [{}] call succeeded in {}ms",
                event.getCircuitBreakerName(),
                event.getElapsedDuration().toMillis()
            ))
            .onCallNotPermitted(event -> log.warn(
                "🚫 CircuitBreaker [{}] OPEN — call rejected immediately",
                event.getCircuitBreakerName()
            ));
    }

    private void attachRetryListeners(io.github.resilience4j.retry.Retry retry) {
        retry.getEventPublisher()
            .onRetry(event -> log.warn(
                "🔄 Retry [{}] attempt #{} after error: {}",
                event.getName(),
                event.getNumberOfRetryAttempts(),
                event.getLastThrowable() != null ? event.getLastThrowable().getMessage() : "unknown"
            ))
            .onSuccess(event -> {
                if (event.getNumberOfRetryAttempts() > 0) {
                    log.info("✅ Retry [{}] succeeded after {} attempt(s)",
                        event.getName(), event.getNumberOfRetryAttempts());
                }
            })
            .onError(event -> log.error(
                "💀 Retry [{}] exhausted all {} attempts. Last error: {}",
                event.getName(),
                event.getNumberOfRetryAttempts(),
                event.getLastThrowable().getMessage()
            ));
    }
}
