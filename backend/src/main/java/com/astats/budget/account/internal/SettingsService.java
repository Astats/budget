package com.astats.budget.account.internal;

import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.NotFoundException;
import com.astats.budget.shared.PreconditionFailedException;
import com.astats.budget.shared.UnprocessableEntityException;
import io.micrometer.observation.annotation.Observed;
import java.time.Clock;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The signed-in user's settings. Every user has them from the first sign-in on. */
@Service
@Observed
public class SettingsService {

    public record Settings(String baseCurrency, String locale, String theme) {}

    public record VersionedSettings(Settings settings, long version) {}

    private final UserSettingsRepository repository;
    private final CurrentUser currentUser;
    private final Clock clock;

    SettingsService(UserSettingsRepository repository, CurrentUser currentUser, Clock clock) {
        this.repository = repository;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public VersionedSettings get() {
        return toVersioned(find());
    }

    /** Replaces the settings if {@code expectedVersion} is still the current one. */
    @Transactional
    public VersionedSettings replace(Settings settings, long expectedVersion) {
        if (!CurrencyCode.isValid(settings.baseCurrency())) {
            throw new UnprocessableEntityException("unknown-currency");
        }
        UserSettingsEntity entity = find();
        if (versionOf(entity) != expectedVersion) {
            throw new PreconditionFailedException();
        }
        entity.replaceWith(
                CurrencyCode.of(settings.baseCurrency()), settings.locale(), settings.theme(), clock.instant());
        repository.flush(); // increments the version we return, and detects a concurrent change
        return toVersioned(entity);
    }

    private UserSettingsEntity find() {
        return repository.findByUserId(currentUser.requireId()).orElseThrow(NotFoundException::new);
    }

    private static VersionedSettings toVersioned(UserSettingsEntity entity) {
        return new VersionedSettings(
                new Settings(entity.baseCurrency().code(), entity.locale(), entity.theme()), versionOf(entity));
    }

    private static long versionOf(UserSettingsEntity entity) {
        return Objects.requireNonNull(entity.version(), "version of saved settings");
    }
}
