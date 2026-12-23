package com.astats.budget.account.internal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

interface UserRepository extends Repository<UserEntity, UUID> {

    UserEntity save(UserEntity user);

    Optional<UserEntity> findByIssuerAndSubject(String issuer, String subject);
}
