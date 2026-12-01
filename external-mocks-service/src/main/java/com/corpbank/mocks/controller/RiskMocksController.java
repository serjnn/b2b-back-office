package com.corpbank.mocks.controller;

import com.corpbank.common.domain.CheckStatus;
import com.corpbank.mocks.controller.MockExceptionHandler.SimulatedExternalFailureException;
import com.corpbank.mocks.dto.AntiFraudRequest;
import com.corpbank.mocks.dto.AntiFraudResponse;
import com.corpbank.mocks.dto.BkiCheckResponse;
import com.corpbank.mocks.dto.FnsCheckResponse;
import com.corpbank.mocks.dto.SparkCheckResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;

@RestController
@RequestMapping("/mock")
@Validated
public class RiskMocksController {

    private static final Logger log = LoggerFactory.getLogger(RiskMocksController.class);
    private static final BigDecimal HIGH_AMOUNT_THRESHOLD = new BigDecimal("500000000");

    @GetMapping("/fns/check/{inn}")
    public FnsCheckResponse checkFns(
            @PathVariable
            @Pattern(regexp = "^(\\d{10}|\\d{12})$", message = "INN must be 10 or 12 digits")
            String inn) {
        log.info("FNS check requested for inn={}", inn);
        if (inn.endsWith("999")) {
            return new FnsCheckResponse(
                    inn,
                    CheckStatus.STOP_FACTOR,
                    false,
                    true,
                    true,
                    "STOP_FACTOR: FNS tax arrears and active bank account freeze"
            );
        }
        return new FnsCheckResponse(
                inn,
                CheckStatus.OK,
                true,
                false,
                false,
                "Active taxpayer with no arrears or account freezes"
        );
    }

    @GetMapping("/spark/{inn}")
    public SparkCheckResponse checkSpark(
            @PathVariable
            @Pattern(regexp = "^(\\d{10}|\\d{12})$", message = "INN must be 10 or 12 digits")
            String inn) {
        log.info("SPARK check requested for inn={}", inn);
        if (inn.endsWith("555")) {
            return new SparkCheckResponse(
                    inn,
                    CheckStatus.WARNING,
                    4,
                    "Arbitration warning: 4 active commercial claims detected"
            );
        }
        return new SparkCheckResponse(
                inn,
                CheckStatus.OK,
                0,
                "No negative arbitration or bankruptcy indicators"
        );
    }

    @GetMapping("/bki/{inn}")
    public BkiCheckResponse checkBki(
            @PathVariable
            @Pattern(regexp = "^(\\d{10}|\\d{12})$", message = "INN must be 10 or 12 digits")
            String inn) {
        log.info("BKI check requested for inn={}", inn);
        if (inn.endsWith("777")) {
            return new BkiCheckResponse(
                    inn,
                    CheckStatus.WARNING,
                    510,
                    true,
                    "Historical overdue debt flagged in credit bureau"
            );
        }
        return new BkiCheckResponse(
                inn,
                CheckStatus.OK,
                845,
                false,
                "Clean credit history"
        );
    }

    @PostMapping("/antifraud/evaluate")
    public AntiFraudResponse evaluateAntiFraud(
            @Valid @RequestBody AntiFraudRequest request,
            @RequestHeader(value = "X-Simulate-Delay-Ms", required = false) Long headerDelayMs,
            @RequestParam(value = "simulateDelayMs", required = false) Long paramDelayMs,
            @RequestHeader(value = "X-Simulate-Error", required = false) String headerError,
            @RequestParam(value = "simulateError", required = false) String paramError) {

        Long delayMs = headerDelayMs != null ? headerDelayMs : paramDelayMs;
        if (delayMs != null && delayMs > 0) {
            long boundedDelay = Math.min(delayMs, 30_000L);
            log.warn("Simulating Anti-Fraud latency of {} ms for dealId={}", boundedDelay, request.dealId());
            try {
                Thread.sleep(boundedDelay);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }

        String errorFlag = headerError != null ? headerError : paramError;
        if (errorFlag != null && !errorFlag.isBlank() && !"false".equalsIgnoreCase(errorFlag)) {
            HttpStatus status = "500".equals(errorFlag)
                    ? HttpStatus.INTERNAL_SERVER_ERROR
                    : HttpStatus.SERVICE_UNAVAILABLE;
            throw new SimulatedExternalFailureException(status, "Simulated Anti-Fraud downstream failure");
        }

        boolean stopFactor = (request.inn() != null && request.inn().endsWith("666"))
                || request.requestedAmount().compareTo(HIGH_AMOUNT_THRESHOLD) > 0;
        if (stopFactor) {
            return new AntiFraudResponse(
                    request.dealId(),
                    CheckStatus.STOP_FACTOR,
                    95,
                    "Anti-Fraud stop factor triggered"
            );
        }
        return new AntiFraudResponse(
                request.dealId(),
                CheckStatus.OK,
                12,
                "No fraud anomalies detected"
        );
    }
}
