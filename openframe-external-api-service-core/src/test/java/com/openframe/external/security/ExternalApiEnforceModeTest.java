package com.openframe.external.security;

import com.openframe.access.AccessLookupException;
import com.openframe.access.AccessRefusedException;
import com.openframe.access.AccessResolver;
import com.openframe.core.exception.BaseGlobalExceptionHandler;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.external.exception.GlobalExceptionHandler;
import com.openframe.security.access.BuiltInRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static com.openframe.core.constants.HttpHeaders.X_API_KEY_ID;
import static com.openframe.core.constants.HttpHeaders.X_USER_ID;
import static com.openframe.external.security.ApiKeys.KEY_ID;
import static com.openframe.external.security.ApiKeys.OWNER;
import static com.openframe.external.security.ApiKeys.TENANT;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@code enforce}: the key, read again from the store, is the request's authentication. */
@WebMvcTest(controllers = KeyProbeController.class,
        properties = ExternalApiSecurityConfig.MODE_PROPERTY + "=enforce")
@ContextConfiguration(classes = {ExternalApiSecurityConfig.class, KeyProbeController.class,
        GlobalExceptionHandler.class, BaseGlobalExceptionHandler.class})
class ExternalApiEnforceModeTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccessResolver accessResolver;

    @MockitoBean
    private TenantIdProvider tenantIdProvider;

    @BeforeEach
    void setUp() {
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT);
    }

    @Test
    void aValidKey_isTheAuthenticationAndActsAsItsStoredOwner() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID)).thenReturn(ApiKeys.holding(BuiltInRole.ADMIN));

        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isOk())
                .andExpect(content().string("key:" + OWNER));
    }

    @Test
    void aKeyLimitedToSomeCustomers_limitsTheRequestToThem() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID))
                .thenReturn(ApiKeys.holding(BuiltInRole.TECHNICIAN, "org-b", "org-a"));

        mockMvc.perform(get(KeyProbeController.CUSTOMERS_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isOk())
                .andExpect(content().string("org-a,org-b"));
    }

    @Test
    void aKeyWithEveryCustomer_doesNotLimitTheRequest() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID)).thenReturn(ApiKeys.holding(BuiltInRole.ADMIN));

        mockMvc.perform(get(KeyProbeController.CUSTOMERS_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isOk())
                .andExpect(content().string("every customer"));
    }

    @Test
    void aKeyWithoutTheOwnerHeader_actsAsItsStoredOwner() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID)).thenReturn(ApiKeys.holding(BuiltInRole.ADMIN));

        mockMvc.perform(get(KeyProbeController.TOOLS_PATH).header(X_API_KEY_ID, KEY_ID))
                .andExpect(status().isOk())
                .andExpect(content().string("key:" + OWNER));
    }

    @Test
    void aHeaderNamingAnotherOwner_isRefused() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID)).thenReturn(ApiKeys.holding(BuiltInRole.ADMIN));

        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, "someone-else"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void aRefusedKey_is401() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID))
                .thenThrow(new AccessRefusedException("API key is disabled or expired: " + KEY_ID));

        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.message").value("The API key is not valid for this request"));
    }

    @Test
    void storeDown_is503WithRetryAfter() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID))
                .thenThrow(new AccessLookupException("Access lookup failed",
                        new DataAccessResourceFailureException("mongo down")));

        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, ApiKeyEntryPoint.RETRY_AFTER_SECONDS))
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }

    @Test
    void noKey_onTheApiOrTheToolPassthrough_is401() throws Exception {
        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_USER_ID, OWNER))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(KeyProbeController.TOOLS_PATH))
                .andExpect(status().isUnauthorized());
        verify(accessResolver, never()).resolveApiKeyWithOwner(TENANT, KEY_ID);
    }

    @Test
    void noKey_onTheDocs_isServed() throws Exception {
        mockMvc.perform(get(KeyProbeController.DOCS_PATH))
                .andExpect(status().isOk())
                .andExpect(content().string("none"));
    }

    @Test
    void theKeysRole_decidesThePermission() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID))
                .thenReturn(ApiKeys.holding(BuiltInRole.TECHNICIAN))
                .thenReturn(ApiKeys.holding(BuiltInRole.READ_ONLY));

        mockMvc.perform(post(KeyProbeController.MANAGE_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isOk());
        mockMvc.perform(post(KeyProbeController.MANAGE_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void noSessionIsCreated() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID)).thenReturn(ApiKeys.holding(BuiltInRole.ADMIN));

        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_API_KEY_ID, KEY_ID))
                .andExpect(status().isOk())
                .andExpect(result -> org.assertj.core.api.Assertions
                        .assertThat(result.getRequest().getSession(false)).isNull());
    }
}
