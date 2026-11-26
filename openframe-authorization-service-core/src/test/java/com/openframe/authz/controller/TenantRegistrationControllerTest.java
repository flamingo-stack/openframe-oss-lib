package com.openframe.authz.controller;

import com.openframe.authz.dto.TenantRegistrationRequest;
import com.openframe.authz.dto.Touchpoint;
import com.openframe.authz.security.RegistrationSessionLogin;
import com.openframe.authz.service.tenant.TenantRegistrationService;
import com.openframe.authz.service.user.UserService;
import com.openframe.data.document.tenant.TenantStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.Errors;
import org.springframework.validation.Validator;

import static com.openframe.authz.support.SsoTestFixtures.tenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class TenantRegistrationControllerTest {

    private static final String REGISTRATION_BODY = """
            {"email":"founder@newco.com","firstName":"Fo","lastName":"Under","password":"Secret#123",
             "tenantName":"NewCo","tenantDomain":"newco.example.com","attribution":%s}""";

    @Mock
    private TenantRegistrationService registrationService;
    @Mock
    private UserService userService;
    @Mock
    private RegistrationSessionLogin registrationSessionLogin;
    @Captor
    private ArgumentCaptor<TenantRegistrationRequest> registration;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .standaloneSetup(new TenantRegistrationController(registrationService, userService, registrationSessionLogin))
                .setValidator(new BindingOnlyValidator())
                .build();
    }

    @Test
    void register_attributionStartedInDesktop_registersWithTheMarker() throws Exception {
        // setup
        when(registrationService.registerTenant(any(TenantRegistrationRequest.class))).thenReturn(tenant("newco", TenantStatus.ACTIVE));

        // execution
        mockMvc.perform(post("/oauth/register").contentType(APPLICATION_JSON)
                        .content(REGISTRATION_BODY.formatted("{\"startedIn\":\"desktop\",\"heardFrom\":\"search\"}")))
                .andExpect(status().isOk());

        // verifications
        assertThat(registeredAttribution())
                .returns("desktop", Touchpoint::getStartedIn)
                .returns("search", Touchpoint::getHeardFrom);
    }

    @Test
    void register_attributionWithoutStartedIn_registersWithoutMarker() throws Exception {
        // setup
        when(registrationService.registerTenant(any(TenantRegistrationRequest.class))).thenReturn(tenant("newco", TenantStatus.ACTIVE));

        // execution
        mockMvc.perform(post("/oauth/register").contentType(APPLICATION_JSON)
                        .content(REGISTRATION_BODY.formatted("{\"heardFrom\":\"search\"}")))
                .andExpect(status().isOk());

        // verifications
        assertThat(registeredAttribution().getStartedIn()).isNull();
    }

    private Touchpoint registeredAttribution() {
        verify(registrationService).registerTenant(registration.capture());
        return registration.getValue().getAttribution();
    }

    private static final class BindingOnlyValidator implements Validator {

        @Override
        public boolean supports(Class<?> clazz) {
            return false;
        }

        @Override
        public void validate(Object target, Errors errors) {
        }
    }
}
