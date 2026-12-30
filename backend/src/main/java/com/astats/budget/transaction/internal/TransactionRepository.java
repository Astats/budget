package com.astats.budget.transaction.internal;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** Narrow on purpose: every read names the user (AD6), so there is no inherited {@code findAll()}. */
interface TransactionRepository extends Repository<TransactionEntity, UUID> {

    TransactionEntity save(TransactionEntity transaction);

    void flush();

    Optional<TransactionEntity> findByIdAndUserIdAndDeletedAtIsNull(UUID id, UUID userId);

    /** Also finds a deleted transaction. Others wait before they change it. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("from TransactionEntity t where t.id = :id and t.userId = :userId")
    Optional<TransactionEntity> findForRestore(UUID id, UUID userId);

    /** Whether more than {@code count} transactions aren't deleted. Stops counting there. */
    @Query(value = """
                    SELECT EXISTS (
                        SELECT FROM transactions WHERE user_id = :userId AND deleted_at IS NULL
                        OFFSET :count)""", nativeQuery = true)
    boolean hasMoreThan(int count, UUID userId);
}
