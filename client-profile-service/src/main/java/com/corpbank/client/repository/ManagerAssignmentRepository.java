package com.corpbank.client.repository;

import com.corpbank.client.domain.ManagerAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ManagerAssignmentRepository extends JpaRepository<ManagerAssignment, UUID> {

    @Query("""
            select ma from ManagerAssignment ma
            where ma.client.clientId in :clientIds
              and ma.active = true
            """)
    List<ManagerAssignment> findActiveByClientIds(@Param("clientIds") Collection<UUID> clientIds);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update ManagerAssignment ma
            set ma.active = false
            where ma.client.clientId = :clientId
              and ma.active = true
            """)
    int deactivateActiveByClientId(@Param("clientId") UUID clientId);
}
