package com.corpbank.integration.service;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.domain.CheckStatus;
import com.corpbank.integration.dto.AntiFraudRequest;
import com.corpbank.integration.dto.AntiFraudResponse;
import com.corpbank.integration.dto.BkiCheckResponse;
import com.corpbank.integration.dto.CheckExecutionOutcome;
import com.corpbank.integration.dto.FnsCheckResponse;
import com.corpbank.integration.dto.SparkCheckResponse;
import com.corpbank.integration.feign.ExternalMocksFeignClient;
import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.timelimiter.annotation.TimeLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

@Service
public class ResilientExternalChecksClient {

    private static final Logger log = LoggerFactory.getLogger(ResilientExternalChecksClient.class);

    private final ExternalMocksFeignClient externalMocksClient;
    private final ExecutorService verificationExecutor;

    public ResilientExternalChecksClient(
            ExternalMocksFeignClient externalMocksClient,
            @Qualifier("externalVerificationExecutor") ExecutorService verificationExecutor) {
        this.externalMocksClient = externalMocksClient;
        this.verificationExecutor = verificationExecutor;
    }

    @CircuitBreaker(name = "fns", fallbackMethod = "fnsFallback")
    @TimeLimiter(name = "fns")
    @Bulkhead(name = "fns")
    public CompletableFuture<CheckExecutionOutcome> checkFnsAsync(String inn) {
        return submitAsync(() -> {
            long start = System.currentTimeMillis();
            FnsCheckResponse resp = externalMocksClient.checkFns(inn);
            return new CheckExecutionOutcome(
                    CheckSource.FNS,
                    resp.status(),
                    System.currentTimeMillis() - start,
                    resp.details(),
                    false
            );
        });
    }

    @CircuitBreaker(name = "spark", fallbackMethod = "sparkFallback")
    @TimeLimiter(name = "spark")
    @Bulkhead(name = "spark")
    public CompletableFuture<CheckExecutionOutcome> checkSparkAsync(String inn) {
        return submitAsync(() -> {
            long start = System.currentTimeMillis();
            SparkCheckResponse resp = externalMocksClient.checkSpark(inn);
            return new CheckExecutionOutcome(
                    CheckSource.SPARK,
                    resp.status(),
                    System.currentTimeMillis() - start,
                    resp.riskSummary(),
                    false
            );
        });
    }

    @CircuitBreaker(name = "bki", fallbackMethod = "bkiFallback")
    @TimeLimiter(name = "bki")
    @Bulkhead(name = "bki")
    public CompletableFuture<CheckExecutionOutcome> checkBkiAsync(String inn) {
        return submitAsync(() -> {
            long start = System.currentTimeMillis();
            BkiCheckResponse resp = externalMocksClient.checkBki(inn);
            return new CheckExecutionOutcome(
                    CheckSource.BKI,
                    resp.status(),
                    System.currentTimeMillis() - start,
                    resp.riskSummary(),
                    false
            );
        });
    }

    @CircuitBreaker(name = "antifraud", fallbackMethod = "antiFraudFallback")
    @TimeLimiter(name = "antifraud")
    @Bulkhead(name = "antifraud")
    public CompletableFuture<CheckExecutionOutcome> checkAntiFraudAsync(AntiFraudRequest request) {
        return submitAsync(() -> {
            long start = System.currentTimeMillis();
            AntiFraudResponse resp = externalMocksClient.evaluateAntiFraud(request);
            return new CheckExecutionOutcome(
                    CheckSource.ANTIFRAUD,
                    resp.status(),
                    System.currentTimeMillis() - start,
                    resp.reason(),
                    false
            );
        });
    }

    private CompletableFuture<CheckExecutionOutcome> fnsFallback(String inn, Throwable ex) {
        return degradedOutcome(CheckSource.FNS, ex);
    }

    private CompletableFuture<CheckExecutionOutcome> sparkFallback(String inn, Throwable ex) {
        return degradedOutcome(CheckSource.SPARK, ex);
    }

    private CompletableFuture<CheckExecutionOutcome> bkiFallback(String inn, Throwable ex) {
        return degradedOutcome(CheckSource.BKI, ex);
    }

    private CompletableFuture<CheckExecutionOutcome> antiFraudFallback(AntiFraudRequest request, Throwable ex) {
        return degradedOutcome(CheckSource.ANTIFRAUD, ex);
    }

    private CompletableFuture<CheckExecutionOutcome> degradedOutcome(CheckSource source, Throwable ex) {
        log.warn("Resilience4j fallback activated for source={} cause={}", source, ex.getClass().getSimpleName());
        return CompletableFuture.completedFuture(new CheckExecutionOutcome(
                source,
                CheckStatus.DEGRADED_FALLBACK,
                0L,
                "Degraded fallback triggered: " + ex.getClass().getSimpleName(),
                false
        ));
    }

    private CompletableFuture<CheckExecutionOutcome> submitAsync(Supplier<CheckExecutionOutcome> task) {
        try {
            return CompletableFuture.supplyAsync(task, verificationExecutor);
        } catch (RejectedExecutionException ex) {
            return CompletableFuture.failedFuture(ex);
        }
    }
}
