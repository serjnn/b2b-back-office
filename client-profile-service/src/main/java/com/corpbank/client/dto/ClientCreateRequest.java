package com.corpbank.client.dto;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "entityType")
@JsonSubTypes({
        @JsonSubTypes.Type(value = LegalEntityCreateRequest.class, name = "LEGAL_ENTITY"),
        @JsonSubTypes.Type(value = IeCreateRequest.class, name = "IE")
})
public sealed interface ClientCreateRequest permits LegalEntityCreateRequest, IeCreateRequest {

    String inn();

    String ogrn();

    String okvedMain();

    String segment();

    String riskLevel();

    String managerTabNumber();

    String departmentCode();
}
