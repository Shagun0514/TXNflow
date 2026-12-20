package com.txnflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.txnflow.config.SecurityConfiguration;
import com.txnflow.controller.AuthenticationController;
import com.txnflow.controller.UserController;
import com.txnflow.model.User;
import com.txnflow.service.TxnFlowOidcUserService;
import com.txnflow.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {UserController.class, AuthenticationController.class})
@Import(SecurityConfiguration.class)
class CsrfProtectionTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @MockitoBean UserService users;
    @MockitoBean TxnFlowOidcUserService oidcUsers;

    @Test
    void invalidCsrfTokenRejectsAuthenticatedPostBeforeMutation() throws Exception {
        mvc.perform(post("/api/users").with(user("csrf-test")).with(csrf().useInvalidToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Test User\",\"email\":\"test@example.test\"}"))
                .andExpect(status().isForbidden());

        verify(users, never()).create(any());
    }

    @Test
    void csrfTokenFromInvalidatedSessionCannotAuthorizeNewRequest() throws Exception {
        var tokenResponse = mvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        String staleToken = objectMapper.readTree(tokenResponse.getResponse().getContentAsString())
                .path("token").asText();
        assertThat(staleToken).isNotBlank();

        MockHttpSession originalSession = (MockHttpSession) tokenResponse.getRequest().getSession(false);
        assertThat(originalSession).isNotNull();
        originalSession.invalidate();

        mvc.perform(post("/api/users").with(user("csrf-test"))
                        .param("_csrf", staleToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Test User\",\"email\":\"test@example.test\"}"))
                .andExpect(status().isForbidden());

        verify(users, never()).create(any());
    }

    @Test
    void getLogoutDoesNotInvalidateAuthenticatedSession() throws Exception {
        MockHttpSession session = new MockHttpSession();
        SecurityContext context = org.springframework.security.core.context.SecurityContextHolder
                .createEmptyContext();
        context.setAuthentication(MockOidcAuthentication.authentication(7, false));
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        when(users.get(7, 7)).thenReturn(new User(7, "Test User", "test@example.test", Instant.EPOCH));

        mvc.perform(get("/logout").session(session))
                .andExpect(status().isOk());

        assertThat(session.isInvalid()).isFalse();
        SecurityContext retainedContext = (SecurityContext) session.getAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        assertThat(retainedContext.getAuthentication().isAuthenticated()).isTrue();
        mvc.perform(get("/api/users/7").session(session))
                .andExpect(status().isOk());
    }

    @Test
    void allUnsafeHttpMethodsRequireCsrfBeforeRouting() throws Exception {
        for (HttpMethod method : List.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)) {
            mvc.perform(request(method, "/__csrf_probe").with(user("csrf-test")))
                    .andExpect(status().isForbidden());

            // This test-only unmatched path proves a valid token passes the CSRF filter;
            // routing then returns 404 without invoking a controller or mutation.
            mvc.perform(request(method, "/__csrf_probe").with(user("csrf-test")).with(csrf()))
                    .andExpect(status().isNotFound());
        }
    }
}
