package com.corpbank.deal.repository;

import com.corpbank.deal.domain.ApiIdempotency;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ApiIdempotencyRepository extends JpaRepository<ApiIdempotency, String> {
}
