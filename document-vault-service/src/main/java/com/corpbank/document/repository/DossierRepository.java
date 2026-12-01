package com.corpbank.document.repository;

import com.corpbank.document.domain.Dossier;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.util.Optional;
import java.util.UUID;

public interface DossierRepository extends MongoRepository<Dossier, UUID> {

    Optional<Dossier> findByDealId(UUID dealId);
}
