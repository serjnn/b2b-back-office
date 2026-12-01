package com.corpbank.deal.repository;

import com.corpbank.deal.domain.DealStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface DealStatusHistoryRepository extends JpaRepository<DealStatusHistory, UUID> {

    @Query("""
            select h from DealStatusHistory h
            where h.deal.dealId in :dealIds
            order by h.changedAt asc
            """)
    List<DealStatusHistory> findByDealIdsOrdered(@Param("dealIds") Collection<UUID> dealIds);
}
