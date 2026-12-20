package com.txnflow.controller;

import com.txnflow.dto.ProvisionIdentityRequest;
import com.txnflow.service.IdentityProvisioningAuthorizationService;
import com.txnflow.service.OidcIdentityService;
import com.txnflow.model.TxnFlowOidcUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

import java.util.Map;

@RestController
@RequestMapping("/api/provisioning/identity-mappings")
public class IdentityProvisioningController {
    private final OidcIdentityService identities;
    private final IdentityProvisioningAuthorizationService authorization;

    public IdentityProvisioningController(OidcIdentityService identities,
                                          IdentityProvisioningAuthorizationService authorization) {
        this.identities = identities;
        this.authorization = authorization;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> provision(@RequestHeader("X-Identity-Provisioning-Token") String token,
                                         @Valid @RequestBody ProvisionIdentityRequest request,
                                         @AuthenticationPrincipal TxnFlowOidcUser authenticatedUser) {
        // Requiring the mapped principal keeps this route inside the authenticated BFF session.
        if (authenticatedUser == null) throw new org.springframework.security.access.AccessDeniedException(
                "Authentication required");
        authorization.requireProvisioningToken(token);
        identities.provision(request.userId(), request.issuer(), request.subject());
        return Map.of("userId", request.userId(), "issuer", request.issuer(), "subject", request.subject());
    }
}
