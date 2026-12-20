package com.txnflow.controller;

import com.txnflow.model.TxnFlowOidcUser;
import com.txnflow.model.User;
import com.txnflow.service.UserService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import com.txnflow.service.KeycloakOperatorRoleMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthenticationController {
    private final UserService users;

    public AuthenticationController(UserService users) {
        this.users = users;
    }

    @GetMapping
    public AuthenticatedUser currentUser(@AuthenticationPrincipal TxnFlowOidcUser principal) {
        User user = users.get(principal.userId(), principal.userId());
        boolean operator = principal.getAuthorities().stream()
                .anyMatch(authority -> KeycloakOperatorRoleMapper.AUTHORITY.equals(authority.getAuthority()));
        return new AuthenticatedUser(user.userId(), user.name(), operator);
    }

    @GetMapping("/csrf")
    public CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    public record AuthenticatedUser(long userId, String name, boolean operator) { }
    public record CsrfResponse(String headerName, String token) { }
}
