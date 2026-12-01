package com.corpbank.client.repository;

import com.corpbank.client.domain.Client;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ClientRepository extends JpaRepository<Client, UUID> {

    boolean existsByInn(String inn);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Client c where c.inn = :inn")
    Optional<Client> findByInnForUpdate(@Param("inn") String inn);

    @Query("""
            select distinct c from Client c
            left join fetch c.managerAssignments ma
            where c.inn = :inn
            """)
    Optional<Client> findByInnWithAssignments(@Param("inn") String inn);

    @Query("""
            select distinct c from Client c
            left join fetch c.managerAssignments ma
            where c.clientId = :clientId
            """)
    Optional<Client> findByIdWithAssignments(@Param("clientId") UUID clientId);

    @Query("""
            select le.clientId, h.holdingId, h.holdingName
            from LegalEntity le
            join le.holding h
            where le.clientId in :clientIds
            """)
    List<Object[]> findHoldingSummariesByClientIds(@Param("clientIds") Collection<UUID> clientIds);
}
