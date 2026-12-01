package com.corpbank.deal.feign;

import com.corpbank.deal.dto.ClientSummaryDto;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.UUID;

@FeignClient(name = "client-profile-client", url = "${corp.deals.client-profile-base-url}")
public interface ClientProfileFeignClient {

    @GetMapping("/api/v1/clients/id/{clientId}")
    ClientSummaryDto getClientById(
            @PathVariable("clientId") UUID clientId,
            @RequestHeader("X-User-Role") String role);
}
