package com.txnflow;

import com.txnflow.config.SecurityConfiguration;
import com.txnflow.controller.RiskReviewController;
import com.txnflow.repository.RiskReviewRepository;
import com.txnflow.service.OperatorAuthorizationService;
import com.txnflow.service.TxnFlowOidcUserService;
import com.txnflow.service.TransferService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = RiskReviewController.class)
@Import({SecurityConfiguration.class, OperatorAuthorizationService.class})
class OperatorAuthorizationWebTest {
    @Autowired MockMvc mvc;
    @MockitoBean TxnFlowOidcUserService oidcUsers;
    @MockitoBean TransferService transfers;
    @MockitoBean RiskReviewRepository reviews;

    @Test
    void unauthenticatedVisitorCannotReadOperatorReviews() throws Exception {
        mvc.perform(get("/api/risk/reviews"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/risk/reviews/99/recover").with(csrf())
                        .contentType("application/json").content("{\"note\":\"unauthenticated\"}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(transfers, reviews);
    }

    @Test
    void customerCannotReadOperatorReviewsOrEscalateWithRequestData() throws Exception {
        mvc.perform(get("/api/risk/reviews")
                        .with(MockOidcAuthentication.user(1077))
                        .header("X-Role", "txnflow-operator")
                        .header("X-Authorities", "txnflow-operator")
                        .param("userId", "1")
                        .param("role", "txnflow-operator"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/risk/reviews/retries").with(MockOidcAuthentication.user(1077)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/risk/reviews/99/recover")
                        .with(MockOidcAuthentication.user(1077)).with(csrf())
                        .contentType("application/json").content("{\"note\":\"not authorized\"}"))
                .andExpect(status().isForbidden());

        // Security rejects this valid, state-changing request before the controller or service runs.
        mvc.perform(post("/api/accounts/2139/deposit")
                        .with(MockOidcAuthentication.user(1077)).with(csrf())
                        .header("X-Role", "txnflow-operator")
                        .contentType("application/json")
                        .content("{\"amount\":1,\"currency\":\"INR\",\"userId\":1,\"role\":\"txnflow-operator\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(transfers, reviews);
    }

    @Test
    void mappedOperatorCanReadPermittedOperatorEndpoints() throws Exception {
        when(transfers.pendingReviews()).thenReturn(List.of());
        when(reviews.metrics()).thenReturn(Map.of("pendingReviews", 0));
        when(reviews.history(99L)).thenReturn(List.of());
        when(reviews.retryQueue(200, 30)).thenReturn(List.of());

        mvc.perform(get("/api/risk/reviews").with(MockOidcAuthentication.operator(1088)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/risk/reviews/metrics").with(MockOidcAuthentication.operator(1088)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/risk/reviews/99/history").with(MockOidcAuthentication.operator(1088)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/risk/reviews/retries").with(MockOidcAuthentication.operator(1088)))
                .andExpect(status().isOk());

        verify(transfers).pendingReviews();
        verify(reviews).metrics();
        verify(reviews).history(99L);
        verify(reviews).retryQueue(200, 30);
    }

    @Test
    void onlyMappedOperatorCanSubmitCsrfProtectedDecisionWithPrincipalActor() throws Exception {
        mvc.perform(post("/api/risk/reviews/99/decision")
                        .with(MockOidcAuthentication.operator(1088))
                        .contentType("application/json")
                        .content("{\"decision\":\"REJECTED\",\"note\":\"reviewed\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/risk/reviews/99/decision")
                        .with(MockOidcAuthentication.operator(1088)).with(csrf())
                        .contentType("application/json")
                        .content("{\"decision\":\"REJECTED\",\"note\":\"reviewed\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/risk/reviews/99/recover")
                        .with(MockOidcAuthentication.operator(1088)).with(csrf())
                        .contentType("application/json").content("{\"note\":\"retry risk service\"}"))
                .andExpect(status().isOk());
        verify(transfers).resolveReview(eq(99L), argThat(principal -> principal.userId() == 1088L),
                eq("REJECTED"), eq("reviewed"));
        verify(transfers).recoverRiskAssessment(eq(99L), argThat(principal -> principal.userId() == 1088L),
                eq("retry risk service"));
    }
}
