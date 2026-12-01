package com.corpbank.deal.repository;

import com.corpbank.deal.domain.Deal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface DealRepository extends JpaRepository<Deal, UUID> {

    @Query("""
            select distinct d from Deal d
            left join fetch d.statusHistory h
            where d.dealId = :dealId
            """)
    Optional<Deal> findByIdWithHistory(@Param("dealId") UUID dealId);
}
