package com.txnflow;

import com.txnflow.model.User;
import com.txnflow.repository.UserIdentityRepository;
import com.txnflow.repository.UserRepository;
import com.txnflow.service.OidcIdentityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OidcIdentityServiceTest {
    private static final String ISSUER = "http://127.0.0.1:8081/realms/txnflow-local";
    @Mock UserIdentityRepository identities;
    @Mock UserRepository users;
    private OidcIdentityService service;

    @BeforeEach
    void setUp() { service = new OidcIdentityService(identities, users, ISSUER); }

    @Test
    void resolvesOnlyExactIssuerAndSubjectPair() {
        when(identities.findUserId(ISSUER, "sub-123")).thenReturn(Optional.of(41L));

        assertThat(service.resolve(ISSUER, "sub-123")).isEqualTo(41L);

        verify(identities).findUserId(ISSUER, "sub-123");
        verifyNoInteractions(users);
    }

    @Test
    void differentIssuerCannotReuseMatchingSubject() {
        assertThatThrownBy(() -> service.resolve(ISSUER + "/other", "sub-123"))
                .isInstanceOf(OAuth2AuthenticationException.class);
        verifyNoInteractions(identities, users);
    }

    @Test
    void unknownSubjectIsDeniedEvenWhenItsEmailCouldCollideWithAnExistingUser() {
        when(identities.findUserId(ISSUER, "new-subject")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resolve(ISSUER, "new-subject"))
                .isInstanceOf(OAuth2AuthenticationException.class);

        verify(identities).findUserId(ISSUER, "new-subject");
        // Resolution never queries users by email or otherwise attempts a fallback link.
        verifyNoInteractions(users);
    }

    @Test
    void provisioningRequiresAnExplicitExistingUserIdAndIdentityPair() {
        when(users.findById(41)).thenReturn(Optional.of(new User(41, "Mapped", "same@example.test", Instant.EPOCH)));

        service.provision(41, ISSUER, "explicit-subject");

        verify(identities).create(41, ISSUER, "explicit-subject");
    }

    @Test
    void provisioningRejectsAnIssuerOutsideConfiguredRealmWithoutWriting() {
        assertThatThrownBy(() -> service.provision(41, ISSUER + "/other", "explicit-subject"))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(users, identities);
    }

    @Test
    void provisioningRejectsUnknownTargetUserWithoutWriting() {
        when(users.findById(99)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.provision(99, ISSUER, "explicit-subject"))
                .isInstanceOf(com.txnflow.exception.ResourceNotFoundException.class);

        verify(users).findById(99);
        verifyNoInteractions(identities);
    }

    @Test
    void duplicateIssuerSubjectIsRejectedAndNeverUpdatedToAnotherUser() {
        when(users.findById(99)).thenReturn(Optional.of(new User(99, "Other", "other@example.test", Instant.EPOCH)));
        org.mockito.Mockito.doThrow(new DuplicateKeyException("duplicate mapping"))
                .when(identities).create(99, ISSUER, "already-mapped-subject");

        assertThatThrownBy(() -> service.provision(99, ISSUER, "already-mapped-subject"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Identity is already mapped");

        verify(identities).create(99, ISSUER, "already-mapped-subject");
    }
}
