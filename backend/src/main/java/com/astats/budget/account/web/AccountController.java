package com.astats.budget.account.web;

import com.astats.api.AccountApi;
import com.astats.api.model.AccountDeletion;
import com.astats.api.model.Me;
import com.astats.api.model.Settings;
import com.astats.api.model.Theme;
import com.astats.budget.account.internal.AccountService;
import com.astats.budget.account.internal.AccountService.Profile;
import com.astats.budget.account.internal.SettingsService;
import com.astats.budget.account.internal.SettingsService.VersionedSettings;
import com.astats.budget.account.security.CurrentSession;
import com.astats.budget.shared.web.ETags;
import java.time.ZoneOffset;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AccountController implements AccountApi {

    private final AccountService account;
    private final SettingsService settings;
    private final CurrentSession session;

    AccountController(AccountService account, SettingsService settings, CurrentSession session) {
        this.account = account;
        this.settings = settings;
        this.session = session;
    }

    @Override
    public ResponseEntity<Me> getMe() {
        Profile profile = account.profile()
                .orElseThrow(() -> new AuthenticationCredentialsNotFoundException("account was deleted"));
        return ResponseEntity.ok(new Me()
                .id(profile.id())
                .displayName(profile.displayName())
                .email(profile.email())
                .sessionExpiresAt(session.expiresAt().atOffset(ZoneOffset.UTC)));
    }

    @Override
    public ResponseEntity<Settings> getSettings() {
        return toResponse(settings.get());
    }

    @Override
    public ResponseEntity<Settings> replaceSettings(String ifMatch, Settings body) {
        var replacement = new SettingsService.Settings(
                body.getBaseCurrency(), body.getLocale(), body.getTheme().getValue());
        return toResponse(settings.replace(replacement, ETags.version(ifMatch)));
    }

    @Override
    public ResponseEntity<Void> deleteAccount(AccountDeletion confirmation) {
        account.deleteAccount();
        session.end();
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<Settings> toResponse(VersionedSettings current) {
        SettingsService.Settings values = current.settings();
        return ResponseEntity.ok()
                .eTag(ETags.of(current.version()))
                .body(new Settings()
                        .baseCurrency(values.baseCurrency())
                        .locale(values.locale())
                        .theme(Theme.fromValue(values.theme())));
    }
}
