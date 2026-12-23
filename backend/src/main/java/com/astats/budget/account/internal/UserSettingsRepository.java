package com.astats.budget.account.internal;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

interface UserSettingsRepository extends Repository<UserSettingsEntity, UUID> {

    UserSettingsEntity save(UserSettingsEntity settings);

    Optional<UserSettingsEntity> findByUserId(UUID userId);

    void flush();
}
