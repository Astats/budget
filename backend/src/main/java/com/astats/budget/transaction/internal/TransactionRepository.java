package com.astats.budget.transaction.internal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/** Narrow on purpose: every read names the user (AD6), so there is no inherited {@code findAll()}. */
interface TransactionRepository extends Repository<TransactionEntity, UUID> {

    TransactionEntity save(TransactionEntity transaction);

    Optional<TransactionEntity> findByIdAndUserIdAndDeletedAtIsNull(UUID id, UUID userId);
}
