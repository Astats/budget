package com.astats.budget.account.internal;

import com.astats.budget.account.AuditEvent;
import com.astats.budget.account.UserRegistered;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.IdGenerator;
import io.micrometer.observation.annotation.Observed;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Turns an identity confirmed by the identity provider into one of our users. */
@Service
@Observed
public class SignInService {

    /** Settings of a new user, as in IWA-2. */
    private static final CurrencyCode DEFAULT_CURRENCY = CurrencyCode.of("EUR");

    private static final String DEFAULT_LOCALE = "en";
    private static final String DEFAULT_THEME = "system";

    /** What the ID token says; {@code issuer} and {@code subject} together identify the person. */
    public record Identity(
            String issuer,
            String subject,
            @Nullable String verifiedEmail,
            @Nullable String displayName) {}

    private final UserRepository users;
    private final UserSettingsRepository settings;
    private final AuditLog audit;
    private final CurrentUser currentUser;
    private final ApplicationEventPublisher events;
    private final IdGenerator ids;
    private final Clock clock;
    private final TransactionTemplate transaction;

    SignInService(
            UserRepository users,
            UserSettingsRepository settings,
            AuditLog audit,
            CurrentUser currentUser,
            ApplicationEventPublisher events,
            IdGenerator ids,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.users = users;
        this.settings = settings;
        this.audit = audit;
        this.currentUser = currentUser;
        this.events = events;
        this.ids = ids;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Creates or updates the user and returns their id. Two transactions, because row-level security
     * needs the user's id when a transaction begins: the first finds the id, the second works as that
     * user. If the second fails, the user has no settings yet, so the next sign-in repeats the setup.
     */
    public UUID signIn(Identity identity) {
        Instant now = clock.instant();
        UUID userId = Objects.requireNonNull(transaction.execute(status -> findOrCreate(identity, now)));
        currentUser.callAs(
                userId,
                () -> transaction.execute(status -> {
                    recordSignIn(userId, identity, now);
                    return userId;
                }));
        return userId;
    }

    private UUID findOrCreate(Identity identity, Instant now) {
        return users.findByIssuerAndSubject(identity.issuer(), identity.subject())
                .or(() -> {
                    users.insertIfAbsent(ids.newId(), identity.issuer(), identity.subject(), now);
                    return users.findByIssuerAndSubject(identity.issuer(), identity.subject());
                })
                .orElseThrow()
                .id();
    }

    private void recordSignIn(UUID userId, Identity identity, Instant now) {
        // The lock makes a concurrent first sign-in wait here, so it sees the settings below.
        UserEntity user = users.findAndLockById(userId).orElseThrow();
        user.signedIn(identity.verifiedEmail(), identity.displayName(), now);
        if (settings.findByUserId(userId).isEmpty()) {
            settings.save(new UserSettingsEntity(userId, DEFAULT_CURRENCY, DEFAULT_LOCALE, DEFAULT_THEME, now));
            events.publishEvent(new UserRegistered(userId, now));
        }
        audit.record(AuditEvent.LOGIN_SUCCESS);
    }
}
