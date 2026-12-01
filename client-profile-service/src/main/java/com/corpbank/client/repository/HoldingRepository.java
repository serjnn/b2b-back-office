package com.corpbank.client.repository;

import com.corpbank.client.domain.Holding;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface HoldingRepository extends JpaRepository<Holding, UUID> {
}
