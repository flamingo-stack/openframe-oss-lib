package com.openframe.external.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import static com.openframe.core.constants.HttpHeaders.X_API_KEY_ID;
import static com.openframe.core.constants.HttpHeaders.X_USER_ID;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@code off} (the default): no resolver, no chain, no security headers; every request is served as before. */
@WebMvcTest(controllers = KeyProbeController.class)
@ContextConfiguration(classes = {ExternalApiSecurityConfig.class, KeyProbeController.class})
class ExternalApiOffModeTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void aKeyRequest_isServedWithoutAnyLookup() throws Exception {
        mockMvc.perform(get(KeyProbeController.API_PATH).header(X_API_KEY_ID, "ak_test").header(X_USER_ID, "user-1"))
                .andExpect(status().isOk())
                .andExpect(content().string("none"))
                .andExpect(header().doesNotExist("X-Content-Type-Options"))
                .andExpect(header().doesNotExist("WWW-Authenticate"));
    }

    @Test
    void noKey_isServed() throws Exception {
        mockMvc.perform(get(KeyProbeController.TOOLS_PATH)).andExpect(status().isOk());
    }

    @Test
    void anAnnotatedOperation_isNotChecked() throws Exception {
        mockMvc.perform(post(KeyProbeController.MANAGE_PATH)).andExpect(status().isOk());
    }
}
