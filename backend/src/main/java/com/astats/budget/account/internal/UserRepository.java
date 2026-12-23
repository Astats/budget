package com.astats.budget.account.internal;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface UserRepository extends Repository<UserEntity, UUID> {

    Optional<UserEntity> findById(UUID id);

    Optional<UserEntity> findByIssuerAndSubject(String issuer, String subject);

    /** Two first sign-ins at the same moment: the second waits for the first, then inserts nothing. */
    @Modifying
    @Query(nativeQuery = true, value = """
                    INSERT INTO users (id, issuer, subject, created_at, last_login_at)
                    VALUES (:id, :issuer, :subject, :now, :now)
                    ON CONFLICT (issuer, subject) DO NOTHING""")
    void insertIfAbsent(UUID id, String issuer, String subject, Instant now);

    /** Holds a row lock until the transaction ends, so sign-ins of the same user run one by one. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserEntity u where u.id = :id")
    Optional<UserEntity> findAndLockById(UUID id);
}
