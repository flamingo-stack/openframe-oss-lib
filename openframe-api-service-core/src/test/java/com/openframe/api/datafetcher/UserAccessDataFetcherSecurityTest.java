package com.openframe.api.datafetcher;

import com.openframe.api.service.user.InvitationService;
import com.openframe.api.dto.access.SetDefaultAccessInput;
import com.openframe.api.dto.access.SetUserAccessInput;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.exception.GrantNotAllowedException;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.security.GrantRefusal;
import com.openframe.api.security.GrantRules;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.service.access.CustomerScopeService;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.service.user.UserService;
import com.openframe.data.document.access.AccessPreset;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.AccessSecurityConfiguration;
import com.openframe.security.access.BuiltInRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static com.openframe.api.security.AccessAuthentications.enforce;
import static com.openframe.api.security.AccessAuthentications.modeOff;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code setUserAccess} and {@code setDefaultAccess} through Spring method security, with authorities exactly as
 * the servlet chain builds them; a mode-off {@code ADMIN} token passes through the legacy bridge.
 */
@SpringBootTest(classes = UserAccessDataFetcherSecurityTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class UserAccessDataFetcherSecurityTest {

    private static final RelayIdCodec CODEC = new RelayIdCodec();

    @MockitoBean private UserAccessService userAccessService;
    @MockitoBean private InvitationService invitationService;
    @MockitoBean private UserService userService;
    @MockitoBean private AccessSettingsService accessSettingsService;
    @MockitoBean private RoleService roleService;
    @MockitoBean private RolesFeature rolesFeature;
    @MockitoBean private CustomerScopeService customerScopeService;

    @Autowired private UserAccessDataFetcher fetcher;

    @BeforeEach
    void people() {
        when(rolesFeature.isEnabled()).thenReturn(true);
        when(roleService.requireRole("TECHNICIAN")).thenReturn(RoleView.builder().id("TECHNICIAN")
                .levels(BuiltInRole.TECHNICIAN.getTemplateLevels()).build());
        when(roleService.requireRole("ADMIN")).thenReturn(RoleView.builder().id("ADMIN")
                .levels(BuiltInRole.ADMIN.getTemplateLevels()).build());
        when(userAccessService.requirePerson("u2")).thenReturn(User.builder().id("u2").tenantId("tenant-1")
                .status(UserStatus.ACTIVE).roles(List.of(UserRole.ADMIN)).build());
        when(accessSettingsService.setDefaultPreset(any(), anyString())).thenAnswer(call -> call.getArgument(0));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void setUserAccess_admin_allowed() {
        signIn(enforce("u1", BuiltInRole.ADMIN));

        assertThat(catchThrowable(() -> fetcher.setUserAccess(input("u2", "TECHNICIAN")))).isNull();
        verify(userAccessService).setAccess(any(), any(), any());
    }

    @Test
    void setUserAccess_technician_refusedWithoutTouchingAnyone() {
        signIn(enforce("u1", BuiltInRole.TECHNICIAN));

        assertThat(catchThrowable(() -> fetcher.setUserAccess(input("u2", "TECHNICIAN"))))
                .isInstanceOf(AccessDeniedException.class);
        verify(userAccessService, never()).setAccess(any(), any(), any());
    }

    @Test
    void setUserAccess_yourself_refusedByTheGrantRules() {
        when(userAccessService.requirePerson("u1")).thenReturn(User.builder().id("u1").tenantId("tenant-1")
                .status(UserStatus.ACTIVE).roles(List.of(UserRole.ADMIN)).build());
        signIn(enforce("u1", BuiltInRole.ADMIN));

        Throwable refused = catchThrowable(() -> fetcher.setUserAccess(input("u1", "TECHNICIAN")));

        assertThat(refused).isInstanceOf(GrantNotAllowedException.class);
        assertThat(((GrantNotAllowedException) refused).getRefusal()).isEqualTo(GrantRefusal.SELF);
        verify(userAccessService, never()).setAccess(any(), any(), any());
    }

    @Test
    void setUserAccess_modeOffAdminToken_throughTheLegacyBridge_allowed() {
        signIn(modeOff("u1", "ADMIN"));

        assertThat(catchThrowable(() -> fetcher.setUserAccess(input("u2", "TECHNICIAN")))).isNull();
    }

    @Test
    void setUserAccess_modeOffTokenWithoutRoles_refused() {
        signIn(modeOff("u1"));

        assertThat(catchThrowable(() -> fetcher.setUserAccess(input("u2", "TECHNICIAN"))))
                .isInstanceOf(AccessDeniedException.class);
        verify(userAccessService, never()).setAccess(any(), any(), any());
    }

    @Test
    void setDefaultAccess_admin_allowed_readOnly_refused() {
        signIn(enforce("u1", BuiltInRole.ADMIN));
        assertThat(fetcher.setDefaultAccess(new SetDefaultAccessInput(AccessPreset.ADMIN_ALL_CUSTOMERS)).preset())
                .isEqualTo(AccessPreset.ADMIN_ALL_CUSTOMERS);

        signIn(enforce("u1", BuiltInRole.READ_ONLY));
        assertThat(catchThrowable(() -> fetcher.setDefaultAccess(
                new SetDefaultAccessInput(AccessPreset.READ_ONLY_ALL_CUSTOMERS))))
                .isInstanceOf(AccessDeniedException.class);
    }

    private static SetUserAccessInput input(String userId, String roleId) {
        return SetUserAccessInput.builder().userId(CODEC.encode(NodeType.USER, userId)).roleId(roleId).build();
    }

    private static void signIn(Authentication authentication) {
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    /** The fetcher, the grant rules and the access role hierarchy, with method security on. */
    @SpringBootConfiguration
    @EnableMethodSecurity
    @Import({UserAccessDataFetcher.class, GrantRules.class, GraphQLAccessMapper.class,
            AccessSecurityConfiguration.class})
    static class App {

        @Bean
        RelayIdCodec relayIdCodec() {
            return CODEC;
        }
    }
}
