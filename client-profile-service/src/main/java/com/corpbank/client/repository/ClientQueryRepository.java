package com.corpbank.client.repository;

import com.corpbank.client.domain.Client;
import com.corpbank.common.pagination.CursorToken;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Executes keyset-paginated queries over {@link Client} using {@code (createdAt, clientId)}
 * without SQL {@code OFFSET} and without collection {@code JOIN FETCH}.
 */
@Repository
public class ClientQueryRepository {

    private final EntityManager entityManager;

    public ClientQueryRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public List<Client> findPage(
            String managerTabNumber,
            String segment,
            CursorToken cursor,
            int fetchLimit) {

        StringBuilder jpql = new StringBuilder("select c from Client c where 1=1 ");
        Map<String, Object> params = new HashMap<>();

        if (segment != null && !segment.isBlank()) {
            jpql.append("and c.segment = :segment ");
            params.put("segment", segment.trim());
        }

        if (managerTabNumber != null && !managerTabNumber.isBlank()) {
            jpql.append("""
                    and exists (
                        select 1 from ManagerAssignment ma
                        where ma.client = c
                          and ma.active = true
                          and ma.managerTabNumber = :managerTabNumber
                    )
                    """);
            params.put("managerTabNumber", managerTabNumber.trim());
        }

        if (cursor != null) {
            jpql.append("""
                    and (c.createdAt < :cursorCreatedAt
                         or (c.createdAt = :cursorCreatedAt and c.clientId < :cursorId))
                    """);
            params.put("cursorCreatedAt", cursor.createdAt());
            params.put("cursorId", cursor.id());
        }

        jpql.append("order by c.createdAt desc, c.clientId desc");

        TypedQuery<Client> query = entityManager.createQuery(jpql.toString(), Client.class);
        params.forEach(query::setParameter);
        query.setMaxResults(fetchLimit);
        return query.getResultList();
    }
}
