package com.corpbank.deal.repository;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.pagination.CursorToken;
import com.corpbank.deal.domain.Deal;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
public class DealQueryRepository {

    private final EntityManager entityManager;

    public DealQueryRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public List<Deal> findPage(
            DealStatus status,
            ProductType productType,
            String managerTabNumber,
            CursorToken cursor,
            int fetchLimit) {

        StringBuilder jpql = new StringBuilder("select d from Deal d where 1=1 ");
        Map<String, Object> params = new HashMap<>();

        if (status != null) {
            jpql.append("and d.status = :status ");
            params.put("status", status);
        }
        if (productType != null) {
            jpql.append("and d.productType = :productType ");
            params.put("productType", productType);
        }
        if (managerTabNumber != null && !managerTabNumber.isBlank()) {
            jpql.append("and d.managerTabNumber = :managerTabNumber ");
            params.put("managerTabNumber", managerTabNumber.trim());
        }
        if (cursor != null) {
            jpql.append("""
                    and (d.createdAt < :cursorCreatedAt
                         or (d.createdAt = :cursorCreatedAt and d.dealId < :cursorId))
                    """);
            params.put("cursorCreatedAt", cursor.createdAt());
            params.put("cursorId", cursor.id());
        }

        jpql.append("order by d.createdAt desc, d.dealId desc");

        TypedQuery<Deal> query = entityManager.createQuery(jpql.toString(), Deal.class);
        params.forEach(query::setParameter);
        query.setMaxResults(fetchLimit);
        return query.getResultList();
    }
}
