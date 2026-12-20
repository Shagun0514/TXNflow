package com.txnflow.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import com.txnflow.service.TxnFlowOidcUserService;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import com.txnflow.service.KeycloakOperatorRoleMapper;

@Configuration
public class SecurityConfiguration {
    @Bean
    ClientRegistrationRepository clientRegistrationRepository(
            @Value("${txnflow.oidc.issuer-uri}") String configuredIssuer,
            @Value("${txnflow.oidc.client-id}") String clientId,
            @Value("${txnflow.oidc.client-secret}") String clientSecret,
            @Value("${txnflow.oidc.redirect-uri}") String redirectUri) {
        String issuer = configuredIssuer.replaceAll("/+$", "");
        ClientRegistration registration = ClientRegistration.withRegistrationId("keycloak")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(redirectUri)
                // The BFF only needs the stable OIDC subject; avoid unused profile/email claims.
                .scope("openid")
                .authorizationUri(issuer + "/protocol/openid-connect/auth")
                .tokenUri(issuer + "/protocol/openid-connect/token")
                .jwkSetUri(issuer + "/protocol/openid-connect/certs")
                .userInfoUri(issuer + "/protocol/openid-connect/userinfo")
                .userNameAttributeName("sub")
                .issuerUri(issuer)
                .providerConfigurationMetadata(java.util.Map.of(
                        "end_session_endpoint", issuer + "/protocol/openid-connect/logout"))
                .build();
        return new InMemoryClientRegistrationRepository(registration);
    }

    @Bean
    LogoutSuccessHandler oidcLogoutSuccessHandler(
            ClientRegistrationRepository registrations,
            @Value("${txnflow.oidc.post-logout-redirect-uri}") String postLogoutRedirectUri) {
        var handler = new OidcClientInitiatedLogoutSuccessHandler(registrations);
        handler.setPostLogoutRedirectUri(postLogoutRedirectUri);
        return handler;
    }

    @Bean
    OAuth2AuthorizationRequestResolver pkceAuthorizationRequestResolver(
            ClientRegistrationRepository registrations) {
        var resolver = new DefaultOAuth2AuthorizationRequestResolver(
                registrations, "/oauth2/authorization");
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        return resolver;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            OAuth2AuthorizationRequestResolver authorizationRequestResolver,
                                            LogoutSuccessHandler oidcLogoutSuccessHandler,
                                            TxnFlowOidcUserService txnFlowOidcUserService,
                                            @Value("${txnflow.frontend-url}") String frontendUrl)
            throws Exception {
        http.authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/api/health").permitAll()
                        .requestMatchers("/api/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/users",
                                "/api/provisioning/identity-mappings")
                        .hasAuthority(KeycloakOperatorRoleMapper.PROVISIONER_AUTHORITY)
                        .requestMatchers(HttpMethod.POST, "/api/accounts/*/deposit", "/api/accounts/*/withdraw")
                        .hasAuthority(KeycloakOperatorRoleMapper.AUTHORITY)
                        .requestMatchers("/api/risk/reviews", "/api/risk/reviews/**")
                        .hasAuthority(KeycloakOperatorRoleMapper.AUTHORITY)
                        .anyRequest().authenticated())
                .exceptionHandling(exceptions -> exceptions.defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        PathPatternRequestMatcher.pathPattern("/api/**")))
                .oauth2Login(oauth2 -> oauth2.authorizationEndpoint(endpoint ->
                        endpoint.authorizationRequestResolver(authorizationRequestResolver))
                        .userInfoEndpoint(userInfo -> userInfo.oidcUserService(txnFlowOidcUserService))
                        // Vite proxies the login request with changeOrigin=true, so the saved request
                        // has the backend host. Always return the browser to the frontend after login.
                        .defaultSuccessUrl(frontendUrl, true)
                        .failureHandler((request, response, exception) ->
                                response.sendRedirect(frontendUrl + "?login=failed")))
                .logout(logout -> logout.logoutSuccessHandler(oidcLogoutSuccessHandler));
        // CSRF remains enabled for state-changing requests, including Spring Security's POST /logout.
        return http.build();
    }
}
