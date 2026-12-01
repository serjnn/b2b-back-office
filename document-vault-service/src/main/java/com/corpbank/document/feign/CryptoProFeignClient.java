package com.corpbank.document.feign;

import com.corpbank.document.dto.CryptoProVerifyRequest;
import com.corpbank.document.dto.CryptoProVerifyResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(name = "cryptopro-client", url = "${corp.dossier.cryptopro-base-url}")
public interface CryptoProFeignClient {

    @PostMapping("/mock/cryptopro/verify")
    CryptoProVerifyResponse verify(@RequestBody CryptoProVerifyRequest request);
}
