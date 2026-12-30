package com.openframe.external.security;

import com.openframe.access.AccessLookupException;
import com.openframe.access.AccessRefusedException;
import com.openframe.access.AccessResolver;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.BuiltInRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static com.openframe.core.constants.HttpHeaders.X_API_KEY_ID;
import static com.openframe.core.constants.HttpHeaders.X_USER_ID;
import static com.openframe.external.security.ApiKeys.KEY_ID;
import static com.openframe.external.security.ApiKeys.OWNER;
import static com.openframe.external.security.ApiKeys.TENANT;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@code shadow}: the key is resolved and every would-be refusal logged, but every request is answered as today. */
@WebMvcTest(controllers = KeyProbeController.class,
        properties = ExternalApiSecurityConfig.MODE_PROPERTY + "=shadow")
@ContextConfiguration(classes = {ExternalApiSecurityConfig.class, KeyProbeController.class})
class ExternalApiShadowModeTest {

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
    void aValidKey_isResolvedButNotUsed() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID)).thenReturn(ApiKeys.holding(BuiltInRole.ADMIN));

        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isOk())
                .andExpect(content().string("none"));
        verify(accessResolver).resolveApiKeyWithOwner(TENANT, KEY_ID);
    }

    @Test
    void aRefusedKey_isStillServed() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID))
                .thenThrow(new AccessRefusedException("API key is wider than its owner: " + KEY_ID));

        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isOk());
    }

    @Test
    void anotherOwnerInTheHeader_isStillServed() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID)).thenReturn(ApiKeys.holding(BuiltInRole.ADMIN));

        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, "other"))
                .andExpect(status().isOk());
    }

    @Test
    void storeDown_isStillServed() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID))
                .thenThrow(new AccessLookupException("Access lookup failed",
                        new DataAccessResourceFailureException("mongo down")));

        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isOk());
    }

    @Test
    void anUnexpectedFailure_isStillServed() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID)).thenThrow(new IllegalStateException("bug"));

        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_API_KEY_ID, KEY_ID))
                .andExpect(status().isOk());
    }

    @Test
    void noKey_isStillServed() throws Exception {
        mockMvc.perform(get(KeyProbeController.TOOLS_PATH)).andExpect(status().isOk());
    }

    @Test
    void anAnnotatedOperation_isAnsweredAsTodayWithOrWithoutAKey() throws Exception {
        when(accessResolver.resolveApiKeyWithOwner(TENANT, KEY_ID)).thenReturn(ApiKeys.holding(BuiltInRole.READ_ONLY));

        mockMvc.perform(post(KeyProbeController.MANAGE_PATH)).andExpect(status().isOk());
        mockMvc.perform(post(KeyProbeController.MANAGE_PATH).header(X_API_KEY_ID, KEY_ID).header(X_USER_ID, OWNER))
                .andExpect(status().isOk())
                .andExpect(content().string("none"));
    }
}
