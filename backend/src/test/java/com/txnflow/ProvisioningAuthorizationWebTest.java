package com.txnflow;

import com.txnflow.config.SecurityConfiguration;
import com.txnflow.controller.IdentityProvisioningController;
import com.txnflow.controller.UserController;
import com.txnflow.dto.CreateUserRequest;
import com.txnflow.model.User;
import com.txnflow.service.IdentityProvisioningAuthorizationService;
import com.txnflow.service.OidcIdentityService;
import com.txnflow.service.TxnFlowOidcUserService;
import com.txnflow.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {UserController.class, IdentityProvisioningController.class})
@Import({SecurityConfiguration.class, IdentityProvisioningAuthorizationService.class})
@TestPropertySource(properties = "txnflow.identity-provisioning-token=test-only-provisioning-token")
class ProvisioningAuthorizationWebTest {
    private static final String PROVISIONING_TOKEN = "test-only-provisioning-token";
    private static final String ISSUER = "http://127.0.0.1:8081/realms/txnflow-local";

    @Autowired MockMvc mvc;
    @MockitoBean TxnFlowOidcUserService oidcUsers;
    @MockitoBean UserService users;
    @MockitoBean OidcIdentityService identities;

    @Test
    void anonymousRequestsCannotCreateUsersOrMappings() throws Exception {
        mvc.perform(createUser().with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(provisionIdentity().with(csrf()).header("X-Identity-Provisioning-Token", PROVISIONING_TOKEN))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(users, identities);
    }

    @Test
    void customersCannotCreateUsersOrMappingsEvenWithValidCsrfAndToken() throws Exception {
        mvc.perform(createUser().with(MockOidcAuthentication.user(7)).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(provisionIdentity().with(MockOidcAuthentication.user(7)).with(csrf())
                        .header("X-Identity-Provisioning-Token", PROVISIONING_TOKEN))
                .andExpect(status().isForbidden());

        verifyNoInteractions(users, identities);
    }

    @Test
    void operatorsDoNotReceiveProvisioningPrivileges() throws Exception {
        mvc.perform(createUser().with(MockOidcAuthentication.operator(8)).with(csrf()))
                .andExpect(status().isForbidden());
        mvc.perform(provisionIdentity().with(MockOidcAuthentication.operator(8)).with(csrf())
                        .header("X-Identity-Provisioning-Token", PROVISIONING_TOKEN))
                .andExpect(status().isForbidden());

        verifyNoInteractions(users, identities);
    }

    @Test
    void provisionerCanCreateUserAndProvisionMapping() throws Exception {
        when(users.create(any(CreateUserRequest.class)))
                .thenReturn(new User(9, "New User", "new@example.test", Instant.EPOCH));

        mvc.perform(createUser().with(MockOidcAuthentication.provisioner(9)).with(csrf()))
                .andExpect(status().isCreated());
        mvc.perform(provisionIdentity().with(MockOidcAuthentication.provisioner(9)).with(csrf())
                        .header("X-Identity-Provisioning-Token", PROVISIONING_TOKEN))
                .andExpect(status().isCreated());

        verify(users).create(any(CreateUserRequest.class));
        verify(identities).provision(9, ISSUER, "provisioner-subject");
    }

    @Test
    void missingOrIncorrectProvisioningTokenDoesNotWriteMapping() throws Exception {
        mvc.perform(provisionIdentity().with(MockOidcAuthentication.provisioner(9)).with(csrf()))
                .andExpect(status().isBadRequest());
        mvc.perform(provisionIdentity().with(MockOidcAuthentication.provisioner(9)).with(csrf())
                        .header("X-Identity-Provisioning-Token", "incorrect-test-token"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(identities);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder createUser() {
        return post("/api/users").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"New User\",\"email\":\"new@example.test\"}");
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder provisionIdentity() {
        return post("/api/provisioning/identity-mappings").contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":9,\"issuer\":\"" + ISSUER +
                        "\",\"subject\":\"provisioner-subject\"}");
    }
}
