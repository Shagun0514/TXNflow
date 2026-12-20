package com.txnflow;

import com.txnflow.config.SecurityConfiguration;
import com.txnflow.controller.AuthenticationController;
import com.txnflow.controller.HealthController;
import com.txnflow.controller.UserController;
import com.txnflow.service.TxnFlowOidcUserService;
import com.txnflow.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {HealthController.class, UserController.class, AuthenticationController.class})
@Import(SecurityConfiguration.class)
class SessionSecurityTest {
    @Autowired MockMvc mvc;
    @MockitoBean UserService users;
    @MockitoBean JdbcTemplate jdbc;
    @MockitoBean TxnFlowOidcUserService oidcUsers;

    @org.junit.jupiter.api.BeforeEach
    void healthDatabaseIsAvailable() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(1);
        when(users.get(7, 7)).thenReturn(new com.txnflow.model.User(7, "Test User", "test@example.test", java.time.Instant.EPOCH));
    }

    @Test
    void logoutInvalidatesTheSessionAndOldSessionCannotAccessProtectedApi() throws Exception {
        MockHttpSession originalSession = authenticatedSession();

        mvc.perform(post("/logout").session(originalSession).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/"));

        assertThat(originalSession.isInvalid()).isTrue();
        mvc.perform(get("/api/users/7").session(originalSession))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loggingOutOneSessionLeavesAnotherSessionForSameUserAuthenticated() throws Exception {
        MockHttpSession firstSession = authenticatedSession();
        MockHttpSession secondSession = authenticatedSession();

        mvc.perform(post("/logout").session(firstSession).with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(firstSession.isInvalid()).isTrue();
        assertThat(secondSession.isInvalid()).isFalse();
        mvc.perform(get("/api/auth").session(secondSession))
                .andExpect(status().isOk());
    }

    private MockHttpSession authenticatedSession() {
        MockHttpSession session = new MockHttpSession();
        SecurityContext context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        context.setAuthentication(MockOidcAuthentication.authentication(7, false));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        return session;
    }
}
