package com.corpbank.integration.feign;

import com.corpbank.integration.dto.ClientLookupResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;

import java.util.UUID;

@FeignClient(name = "client-profile-client", url = "${corp.verification.client-profile-base-url}")
public interface ClientProfileFeignClient {

    @GetMapping("/api/v1/clients/id/{clientId}")
    ClientLookupResponse getClientById(
            @PathVariable("clientId") UUID clientId,
            @RequestHeader("X-User-Role") String userRole);
}
