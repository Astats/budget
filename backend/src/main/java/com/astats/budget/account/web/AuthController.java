package com.astats.budget.account.web;

import com.astats.api.AuthApi;
import com.astats.api.model.LogoutResult;
import com.astats.budget.account.internal.AuditEvent;
import com.astats.budget.account.internal.AuditLog;
import com.astats.budget.account.security.CurrentSession;
import com.astats.budget.account.security.LogoutUrls;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AuthController implements AuthApi {

    private final AuditLog audit;
    private final CurrentSession session;
    private final LogoutUrls logoutUrls;

    AuthController(AuditLog audit, CurrentSession session, LogoutUrls logoutUrls) {
        this.audit = audit;
        this.session = session;
        this.logoutUrls = logoutUrls;
    }

    @Override
    public ResponseEntity<LogoutResult> logout() {
        audit.record(AuditEvent.LOGOUT);
        // Before asking the identity provider for anything: our session ends in any case.
        session.end();
        return ResponseEntity.ok(new LogoutResult().logoutUrl(logoutUrls.logoutUrl()));
    }
}
