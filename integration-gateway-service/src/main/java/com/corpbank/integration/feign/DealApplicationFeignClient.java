package com.corpbank.integration.feign;

import com.corpbank.integration.dto.DealLookupResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.UUID;

@FeignClient(name = "deal-application-client", url = "${corp.verification.deal-application-base-url}")
public interface DealApplicationFeignClient {

    @GetMapping("/api/v1/deals/{dealId}")
    DealLookupResponse getDealById(
            @PathVariable("dealId") UUID dealId,
            @RequestHeader("X-User-Role") String userRole);
}
