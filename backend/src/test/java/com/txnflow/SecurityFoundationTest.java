package com.txnflow;

import com.txnflow.config.SecurityConfiguration;
import com.txnflow.controller.HealthController;
import com.txnflow.controller.AuthenticationController;
import com.txnflow.controller.UserController;
import com.txnflow.model.User;
import com.txnflow.service.UserService;
import com.txnflow.service.TxnFlowOidcUserService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {HealthController.class, UserController.class, AuthenticationController.class})
@Import(SecurityConfiguration.class)
class SecurityFoundationTest {
    @Autowired MockMvc mvc;
    @MockitoBean UserService users;
    @MockitoBean JdbcTemplate jdbc;
    @MockitoBean TxnFlowOidcUserService oidcUsers;

    @org.junit.jupiter.api.BeforeEach
    void healthDatabaseIsAvailable() {
        when(jdbc.queryForObject("SELECT 1", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject(org.mockito.ArgumentMatchers
                .contains("FROM information_schema.tables"), eq(Integer.class))).thenReturn(11);
        when(jdbc.queryForObject(org.mockito.ArgumentMatchers
                .contains("FROM information_schema.columns"), eq(Integer.class))).thenReturn(13);
        when(jdbc.queryForObject(org.mockito.ArgumentMatchers
                .contains("FROM schema_migrations WHERE version='V007'"), eq(Integer.class))).thenReturn(1);
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers
                .<org.springframework.jdbc.core.RowMapper<String>>any()))
                .thenReturn(java.util.List.of(
                        "risk_status IN ('REVIEW_APPROVED','REVIEW_REJECTED','RETRY_EXHAUSTED')"));
    }

    @Test
    void healthIsPublicAndPrivateApiRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk());
        mvc.perform(get("/api/users/7")).andExpect(status().isUnauthorized());
    }

    @Test
    void authenticatedTestContextCanUseProtectedRoute() throws Exception {
        when(users.get(7, 7)).thenReturn(new User(7, "Test User", "test@example.test", Instant.EPOCH));
        mvc.perform(get("/api/users/7").with(MockOidcAuthentication.user(7)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(7));
    }

    @Test
    void authenticationEndpointReturnsOnlySafeMappedUserDetails() throws Exception {
        mvc.perform(get("/api/auth")).andExpect(status().isUnauthorized());
        when(users.get(7, 7)).thenReturn(new User(7, "Test User", "test@example.test", Instant.EPOCH));
        mvc.perform(get("/api/auth").with(MockOidcAuthentication.user(7)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(7))
                .andExpect(jsonPath("$.name").value("Test User"))
                .andExpect(jsonPath("$.operator").value(false))
                .andExpect(jsonPath("$.email").doesNotExist());
    }

    @Test
    void authenticationEndpointExposesOnlyBackendResolvedOperatorFlag() throws Exception {
        when(users.get(9, 9)).thenReturn(new User(9, "Operator User", "operator@example.test", Instant.EPOCH));
        mvc.perform(get("/api/auth").with(MockOidcAuthentication.operator(9)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operator").value(true))
                .andExpect(jsonPath("$.accessToken").doesNotExist())
                .andExpect(jsonPath("$.idToken").doesNotExist());
    }

    @Test
    void csrfTokenEndpointIsAvailableForTheLogoutForm() throws Exception {
        mvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headerName").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void csrfIsRequiredForStateChanges() throws Exception {
        when(users.create(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new User(7, "Test User", "test@example.test", Instant.EPOCH));
        mvc.perform(post("/api/users").with(MockOidcAuthentication.provisioner(7))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Test User\",\"email\":\"test@example.test\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/users").with(MockOidcAuthentication.provisioner(7)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Test User\",\"email\":\"test@example.test\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void identityProvisioningStillRequiresAnAuthenticatedSession() throws Exception {
        mvc.perform(post("/api/provisioning/identity-mappings").with(csrf())
                        .header("X-Identity-Provisioning-Token", "provisioning-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":7,\"issuer\":\"http://127.0.0.1:8081/realms/txnflow-local\",\"subject\":\"sub-7\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ordinaryOidcUserCannotReachOperatorRoutesAndOperatorPostsStillRequireCsrf() throws Exception {
        mvc.perform(get("/api/risk/reviews").with(MockOidcAuthentication.user(7)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/accounts/77/deposit").with(MockOidcAuthentication.user(7)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":1,\"currency\":\"INR\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/accounts/77/deposit").with(MockOidcAuthentication.operator(7))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":1,\"currency\":\"INR\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void loginUsesAuthorizationCodeWithPkceAndLogoutInvalidatesSession() throws Exception {
        var login = mvc.perform(get("/oauth2/authorization/keycloak"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("code_challenge="),
                        org.hamcrest.Matchers.containsString("code_challenge_method=S256"),
                        org.hamcrest.Matchers.containsString("scope=openid"))))
                .andReturn();

        MockHttpSession session = new MockHttpSession();
        SecurityContext context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new org.springframework.security.authentication.TestingAuthenticationToken(
                "test-user", "N/A", "ROLE_USER"));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        mvc.perform(post("/logout").session(session))
                .andExpect(status().isForbidden());
        assertThat(session.isInvalid()).isFalse();
        mvc.perform(post("/logout").session(session).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/"));
        assertThat(session.isInvalid()).isTrue();
        assertThat(login.getRequest().getSession(false)).isNotNull();
    }
}
