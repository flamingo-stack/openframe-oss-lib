package com.openframe.api.service.mdm;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.UserType;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.ticket.TicketStatusDefinitionRepository;
import com.openframe.data.repository.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The Default Assignee check of {@link WindowsProfileTicketRuleValidator}: any active staff member of the workspace. */
class WindowsProfileTicketRuleValidatorTest {

    private static final String TENANT = "tenant-a";
    private static final String ASSIGNEE = "person-1";
    private static final String REFUSAL = "Choose an active technician from this workspace";

    private UserRepository users;
    private WindowsProfileTicketRuleValidator validator;

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        validator = new WindowsProfileTicketRuleValidator(mock(TicketStatusDefinitionRepository.class), users);
    }

    @Test
    void activePersonWithACustomRoleAndNoLegacyRoleIsAccepted() {
        givenAssignee(user(TENANT, UserStatus.ACTIVE, List.of(), access("custom-role-id", UserType.STAFF)));

        assertThatCode(() -> validator.validate(TENANT, null, ASSIGNEE)).doesNotThrowAnyException();
    }

    @Test
    void activeTechnicianIsAccepted() {
        givenAssignee(user(TENANT, UserStatus.ACTIVE, List.of(), access("TECHNICIAN", UserType.STAFF)));

        assertThatCode(() -> validator.validate(TENANT, null, ASSIGNEE)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"ADMIN", "OWNER"})
    void adminAndOwnerWithoutStoredAccessAreAcceptedAsBefore(UserRole role) {
        givenAssignee(user(TENANT, UserStatus.ACTIVE, List.of(role), null));

        assertThatCode(() -> validator.validate(TENANT, null, ASSIGNEE)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @EnumSource(value = UserStatus.class, names = {"DELETED", "SELF_DELETED"})
    void personWhoIsNoLongerActiveIsRefused(UserStatus status) {
        givenAssignee(user(TENANT, status, List.of(UserRole.ADMIN), null));

        assertRefused();
    }

    @Test
    void personOfAnotherWorkspaceIsRefused() {
        givenAssignee(user("tenant-b", UserStatus.ACTIVE, List.of(UserRole.ADMIN), null));

        assertRefused();
    }

    @Test
    void clientUserIsRefused() {
        givenAssignee(user(TENANT, UserStatus.ACTIVE, List.of(), access("TECHNICIAN", UserType.CLIENT)));

        assertRefused();
    }

    @Test
    void unknownPersonIsRefused() {
        when(users.findById(ASSIGNEE)).thenReturn(Optional.empty());

        assertRefused();
    }

    @Test
    void noAssigneeIsNotChecked() {
        assertThatCode(() -> validator.validate(TENANT, null, null)).doesNotThrowAnyException();
    }

    private void assertRefused() {
        assertThatThrownBy(() -> validator.validate(TENANT, null, ASSIGNEE))
                .isInstanceOf(BadRequestException.class)
                .hasMessage(REFUSAL);
    }

    private void givenAssignee(User user) {
        when(users.findById(ASSIGNEE)).thenReturn(Optional.of(user));
    }

    private static User user(String tenant, UserStatus status, List<UserRole> roles, AccessAssignment access) {
        User user = new User();
        user.setId(ASSIGNEE);
        user.setTenantId(tenant);
        user.setStatus(status);
        user.setRoles(roles);
        user.setAccess(access);
        return user;
    }

    private static AccessAssignment access(String roleId, UserType userType) {
        return AccessAssignment.builder().roleId(roleId).userType(userType).build();
    }
}
