package com.corpbank.client.feign;

import com.corpbank.client.dto.MdmOrganizationDto;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "mdm-client", url = "${corp.client.mdm-base-url}")
public interface MdmFeignClient {

    @GetMapping("/mock/mdm/organizations/{inn}")
    MdmOrganizationDto getOrganization(@PathVariable("inn") String inn);
}
