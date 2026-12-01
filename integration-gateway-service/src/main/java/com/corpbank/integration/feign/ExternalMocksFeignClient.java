package com.corpbank.integration.feign;

import com.corpbank.integration.dto.AntiFraudRequest;
import com.corpbank.integration.dto.AntiFraudResponse;
import com.corpbank.integration.dto.BkiCheckResponse;
import com.corpbank.integration.dto.FnsCheckResponse;
import com.corpbank.integration.dto.SparkCheckResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "external-mocks-client", url = "${corp.verification.external-mocks-base-url}")
public interface ExternalMocksFeignClient {

    @GetMapping("/mock/fns/check/{inn}")
    FnsCheckResponse checkFns(@PathVariable("inn") String inn);

    @GetMapping("/mock/spark/{inn}")
    SparkCheckResponse checkSpark(@PathVariable("inn") String inn);

    @GetMapping("/mock/bki/{inn}")
    BkiCheckResponse checkBki(@PathVariable("inn") String inn);

    @PostMapping("/mock/antifraud/evaluate")
    AntiFraudResponse evaluateAntiFraud(@RequestBody AntiFraudRequest request);
}
