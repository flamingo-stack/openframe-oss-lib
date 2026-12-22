package com.openframe.gatewayauth;

import com.openframe.security.access.Permissions;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.access.test.WithAccess;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** {@code @WithAccess} against the real servlet chain and method security, Manage implying View included. */
@WebMvcTest(controllers = WithAccessMethodSecurityTest.DevicesController.class)
@ContextConfiguration(classes = {GatewayAuthSecurityConfig.class, AccessDeniedExceptionHandler.class,
        WithAccessMethodSecurityTest.DevicesController.class})
class WithAccessMethodSecurityTest {

    private static final String DEVICES = "/devices";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @WithAccess(role = "TECHNICIAN")
    void aTechnician_managesDevices() throws Exception {
        mockMvc.perform(post(DEVICES)).andExpect(status().isOk());
    }

    @Test
    @WithAccess(role = "TECHNICIAN")
    void aTechnician_viewsDevicesThroughManage() throws Exception {
        mockMvc.perform(get(DEVICES)).andExpect(status().isOk());
    }

    @Test
    @WithAccess(role = "READ_ONLY")
    void readOnly_viewsButDoesNotManage() throws Exception {
        mockMvc.perform(get(DEVICES)).andExpect(status().isOk());
        mockMvc.perform(post(DEVICES)).andExpect(status().isForbidden());
    }

    @Test
    @WithAccess(role = "READ_ONLY")
    void aRefusedPermission_isNamedInTheErrorBody() throws Exception {
        mockMvc.perform(post(DEVICES))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("Access denied"))
                .andExpect(jsonPath("$.permission").value(Permissions.DEVICES_MANAGE))
                .andExpect(jsonPath("$.reason").doesNotExist());
    }

    @Test
    @WithAccess(type = PrincipalType.DEVICE)
    void aDevice_holdsNoPermission() throws Exception {
        mockMvc.perform(get(DEVICES)).andExpect(status().isForbidden());
    }

    @RestController
    static class DevicesController {

        @GetMapping(DEVICES)
        @RequiresPermission(Permissions.DEVICES_VIEW)
        String list() {
            return "devices";
        }

        @PostMapping(DEVICES)
        @RequiresPermission(Permissions.DEVICES_MANAGE)
        String manage() {
            return "managed";
        }
    }
}
