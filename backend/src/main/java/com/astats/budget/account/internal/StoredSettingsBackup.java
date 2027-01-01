package com.astats.budget.account.internal;

import com.astats.budget.account.SettingsBackup;
import com.astats.budget.account.internal.SettingsService.Settings;
import com.astats.budget.shared.CurrencyCode;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(propagation = Propagation.MANDATORY)
class StoredSettingsBackup implements SettingsBackup {

    private final SettingsService service;

    StoredSettingsBackup(SettingsService service) {
        this.service = service;
    }

    @Override
    public Values read() {
        Settings settings = service.get().settings();
        return new Values(CurrencyCode.of(settings.baseCurrency()), settings.locale(), settings.theme());
    }

    @Override
    public void overwrite(Values values) {
        service.replace(
                new Settings(values.baseCurrency().code(), values.locale(), values.theme()),
                service.get().version());
    }
}
