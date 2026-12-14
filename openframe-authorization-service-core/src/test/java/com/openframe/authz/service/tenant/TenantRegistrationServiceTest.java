package com.openframe.authz.service.tenant;

import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.authz.dto.TenantRegistrationRequest;
import com.openframe.authz.security.AuthAudit;
import com.openframe.authz.service.processor.RegistrationProcessor;
import com.openframe.authz.service.user.UserService;
import com.openframe.core.email.EmailDomainPolicy;
import com.openframe.data.document.auth.AuthUser;
import com.openframe.data.document.tenant.Tenant;
import com.openframe.data.document.tenant.TenantStatus;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.service.OrganizationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static com.openframe.authz.support.ServletTestSupport.bind;
import static com.openframe.authz.support.ServletTestSupport.unbind;
import static com.openframe.authz.support.SsoTestFixtures.activeUser;
import static com.openframe.authz.support.SsoTestFixtures.tenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TenantRegistrationServiceTest {

    @Mock
    private UserService userService;
    @Mock
    private TenantService tenantService;
    @Mock
    private RegistrationProcessor registrationProcessor;
    @Mock
    private EmailDomainPolicy emailDomainPolicy;
    @Mock
    private OrganizationService organizationService;
    @Mock(answer = Answers.CALLS_REAL_METHODS)
    private AuditedMethodRunner auditedMethodRunner;
    @Mock
    private AuthAudit authAudit;
    @InjectMocks
    private TenantRegistrationService service;

    private Object registered;

    @AfterEach
    void tearDown() {
        unbind();
    }

    private static TenantRegistrationRequest request(boolean preVerified) {
        return TenantRegistrationRequest.builder()
                .email("Owner@Acme.com").firstName("O").lastName("W").password("Str0ng-password!")
                .tenantName("Acme").tenantDomain("ACME").emailPreVerified(preVerified).build();
    }

    @Test
    void shouldCreateTenantWithOwnerAndLinkOwnerId() {
        Tenant created = tenant("reserved-id", TenantStatus.ACTIVE);
        AuthUser owner = activeUser("owner-1", "reserved-id", "owner@acme.com");
        when(tenantService.existByDomain("acme")).thenReturn(false);
        when(userService.existsActiveByEmail("owner@acme.com")).thenReturn(false);
        when(registrationProcessor.reserveTenantIdForRegistration(any())).thenReturn("reserved-id");
        when(tenantService.createTenant("reserved-id", "Acme", "acme")).thenReturn(created);
        when(userService.registerUser("reserved-id", "owner@acme.com", "O", "W", "Str0ng-password!", List.of(UserRole.OWNER),
                "signup"))
                .thenReturn(owner);
        when(tenantService.save(created)).thenReturn(created);

        Tenant saved = service.registerTenant(request(false));

        assertThat(saved.getOwnerId()).isEqualTo("owner-1");
        verify(organizationService).createDefaultOrganization("reserved-id");
        verify(registrationProcessor).preProcessTenantRegistration(any());
        verify(registrationProcessor).postProcessTenantRegistration(created, owner, request(false));
        verify(userService, never()).registerVerifiedUser(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldCreateVerifiedOwnerForSsoRegistration() {
        Tenant created = tenant("t", TenantStatus.ACTIVE);
        when(registrationProcessor.reserveTenantIdForRegistration(any())).thenReturn("t");
        when(userService.existsActiveByEmail(anyString())).thenReturn(false);
        when(tenantService.createTenant(any(), any(), any())).thenReturn(created);
        when(userService.registerVerifiedUser(any(), any(), any(), any(), any(), any(), any())).thenReturn(activeUser("o", "t", "owner@acme.com"));
        when(tenantService.save(created)).thenReturn(created);

        service.registerTenant(request(true));

        verify(userService, never()).registerUser(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldRejectTakenDomain() {
        when(tenantService.existByDomain("acme")).thenReturn(true);

        assertThatThrownBy(() -> service.registerTenant(request(false))).hasMessageContaining("domain is already in use");
        verify(tenantService, never()).createTenant(any(), any(), any());
        verify(organizationService, never()).createDefaultOrganization(any());
    }

    @Test
    void shouldRejectEmailActiveInAnyTenant() {
        when(userService.existsActiveByEmail("owner@acme.com")).thenReturn(true);

        assertThatThrownBy(() -> service.registerTenant(request(false))).hasMessageContaining("already belongs to another tenant");
        verify(tenantService, never()).createTenant(any(), any(), any());
    }

    @Test
    void shouldRejectBlockedEmailDomainBeforeWritingAnything() {
        doThrow(new IllegalArgumentException("blocked")).when(emailDomainPolicy).ensureEmailAllowed("owner@acme.com");

        assertThatThrownBy(() -> service.registerTenant(request(false))).hasMessage("blocked");
        verify(tenantService, never()).createTenant(any(), any(), any());
        verify(userService, never()).registerUser(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void shouldStopWhenPreProcessingRejects() {
        doThrow(new IllegalStateException("access code required")).when(registrationProcessor).preProcessTenantRegistration(any());

        assertThatThrownBy(() -> service.registerTenant(request(false))).hasMessage("access code required");
        verify(tenantService, never()).createTenant(any(), any(), any());
    }

    @Test
    void registerTenant_refused_eventNamesNoTenant() {
        assertThat(refusedSignup().tenantIdOf().apply(null)).isNull();
    }

    @Test
    void registerTenant_refused_actorIsTheTypedEmailWithNoId() {
        AuditActor typed = AuditActor.fromUser(null, "owner@acme.com", List.of(), null, "platform");
        when(authAudit.unprovenActor("Owner@Acme.com")).thenReturn(typed);

        assertThat(refusedSignup().actorOf().apply(null)).isSameAs(typed);
    }

    @Test
    void registerTenant_refused_targetNameIsTheTypedTenantName() {
        assertThat(refusedSignup().targetNameOf().apply(null)).isEqualTo("Acme Corp");
    }

    @Test
    void registerTenant_refused_domainIsTheTypedOne() {
        assertThat(refusedSignup().detailsFromResult().apply(null)).containsEntry("domain", "acme-hq");
    }

    @Test
    void registerTenant_refused_repeatsAreCountedPerClientAddress() {
        MockHttpServletRequest client = new MockHttpServletRequest();
        client.setRemoteAddr("203.0.113.7");
        bind(client);

        assertThat(refusedSignup().repeatedRefusalKey()).isEqualTo("203.0.113.7");
    }

    @Test
    void registerTenant_registered_domainIsTheSavedTenants() {
        Tenant created = tenant("reserved-id", TenantStatus.ACTIVE);
        when(tenantService.existByDomain("acme")).thenReturn(false);
        when(userService.existsActiveByEmail("owner@acme.com")).thenReturn(false);
        when(registrationProcessor.reserveTenantIdForRegistration(request(false))).thenReturn("reserved-id");
        when(tenantService.createTenant("reserved-id", "Acme", "acme")).thenReturn(created);
        when(userService.registerUser("reserved-id", "owner@acme.com", "O", "W", "Str0ng-password!",
                List.of(UserRole.OWNER), "signup")).thenReturn(activeUser("owner-1", "reserved-id", "owner@acme.com"));
        when(tenantService.save(created)).thenReturn(created);
        doAnswer(invocation -> registered = invocation.callRealMethod())
                .when(auditedMethodRunner).run(any(AuditCall.class), any());

        service.registerTenant(request(false));

        assertThat(auditedCall().detailsFromResult().apply(registered))
                .containsEntry("domain", "reserved-id.example.com");
    }

    private AuditCall refusedSignup() {
        TenantRegistrationRequest typed = TenantRegistrationRequest.builder()
                .email("Owner@Acme.com").tenantName("Acme Corp").tenantDomain("ACME-HQ").build();
        when(tenantService.existByDomain("acme-hq")).thenReturn(true);

        assertThatThrownBy(() -> service.registerTenant(typed))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("This domain is already in use. Please try a different one.");
        return auditedCall();
    }

    private AuditCall auditedCall() {
        ArgumentCaptor<AuditCall> call = ArgumentCaptor.forClass(AuditCall.class);
        verify(auditedMethodRunner).run(call.capture(), any());
        return call.getValue();
    }
}
