package com.corpbank.client.service;

import com.corpbank.client.domain.Client;
import com.corpbank.client.domain.IndividualEntrepreneur;
import com.corpbank.client.domain.LegalEntity;
import com.corpbank.client.domain.ManagerAssignment;
import com.corpbank.client.dto.ClientResponse;
import org.hibernate.Hibernate;

import java.util.UUID;

public final class ClientMapper {

    private ClientMapper() {
    }

    public record HoldingSummary(UUID holdingId, String holdingName) {
    }

    public static ClientResponse toResponse(
            Client rawClient,
            ManagerAssignment activeAssignment,
            HoldingSummary holdingSummary) {

        Object unwrapped = Hibernate.unproxy(rawClient);
        String managerTab = activeAssignment != null ? activeAssignment.getManagerTabNumber() : null;
        String departmentCode = activeAssignment != null ? activeAssignment.getDepartmentCode() : null;

        if (unwrapped instanceof LegalEntity le) {
            return new ClientResponse(
                    le.getClientId(),
                    le.resolveEntityType(),
                    le.getInn(),
                    le.getOgrn(),
                    le.getKpp(),
                    le.getFullName(),
                    le.getShortName(),
                    null,
                    null,
                    null,
                    null,
                    holdingSummary != null ? holdingSummary.holdingId() : null,
                    holdingSummary != null ? holdingSummary.holdingName() : null,
                    le.getOkvedMain(),
                    le.getSegment(),
                    le.getRiskLevel(),
                    managerTab,
                    departmentCode,
                    le.getMdmSyncedAt(),
                    le.getCreatedAt(),
                    le.getVersion()
            );
        }

        if (unwrapped instanceof IndividualEntrepreneur ie) {
            return new ClientResponse(
                    ie.getClientId(),
                    ie.resolveEntityType(),
                    ie.getInn(),
                    ie.getOgrn(),
                    null,
                    null,
                    null,
                    ie.getLastName(),
                    ie.getFirstName(),
                    ie.getMiddleName(),
                    ie.getBirthDate(),
                    null,
                    null,
                    ie.getOkvedMain(),
                    ie.getSegment(),
                    ie.getRiskLevel(),
                    managerTab,
                    departmentCode,
                    ie.getMdmSyncedAt(),
                    ie.getCreatedAt(),
                    ie.getVersion()
            );
        }

        throw new IllegalStateException("Unsupported client subtype: " + unwrapped.getClass().getName());
    }
}
