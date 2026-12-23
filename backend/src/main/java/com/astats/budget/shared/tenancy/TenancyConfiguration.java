package com.astats.budget.shared.tenancy;

import com.astats.budget.shared.CurrentUser;
import org.hibernate.cfg.MultiTenancySettings;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.jpa.autoconfigure.JpaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.JpaVendorAdapter;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

/** Installs both tenancy guards: Hibernate's tenant resolver and the row-level security setting. */
@Configuration(proxyBeanMethods = false)
class TenancyConfiguration {

    @Bean
    HibernatePropertiesCustomizer tenantResolver(CurrentUser currentUser) {
        return properties -> properties.put(
                MultiTenancySettings.MULTI_TENANT_IDENTIFIER_RESOLVER, new CurrentUserTenantResolver(currentUser));
    }

    /** Replaces Spring Boot's adapter: same settings, but with our transaction-aware dialect. */
    @Bean
    JpaVendorAdapter jpaVendorAdapter(JpaProperties properties, CurrentUser currentUser) {
        HibernateJpaVendorAdapter adapter = new HibernateJpaVendorAdapter() {
            @Override
            public HibernateJpaDialect getJpaDialect() {
                return new RowLevelSecurityJpaDialect(currentUser);
            }
        };
        adapter.setShowSql(properties.isShowSql());
        adapter.setDatabasePlatform(properties.getDatabasePlatform());
        adapter.setGenerateDdl(properties.isGenerateDdl());
        return adapter;
    }
}
