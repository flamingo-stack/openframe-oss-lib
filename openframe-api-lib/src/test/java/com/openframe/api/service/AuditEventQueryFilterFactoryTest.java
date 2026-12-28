package com.openframe.api.service;

import com.openframe.api.dto.audit.AuditEventFilterCriteria;
import com.openframe.api.mapper.AuditEventViewMapper;
import com.openframe.data.document.user.User;
import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.data.pinot.model.AuditEventSearch;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.user.UserListFilter;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditEventQueryFilterFactoryTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant THREE_MONTHS_AGO = Instant.parse("2026-08-31T10:00:00Z");

    @Mock private MachineRepository machineRepository;
    @Mock private UserRepository userRepository;
    @Mock private TenantIdProvider tenantIdProvider;
    @Mock private AuditEventViewMapper mapper;
    @Mock private AuditClock clock;
    @InjectMocks private AuditEventQueryFilterFactory factory;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void create_callerLimitedToACustomer_asksOnlyForThatCustomersEvents() {
        // setup
        signInLimitedToOneCustomer();
        AuditEventFilterCriteria children = AuditEventFilterCriteria.builder().parentEventIds(List.of("event-1")).build();
        AuditEventQueryFilter ofEveryCustomer =
                AuditEventQueryFilter.builder().tenantId("tenant-1").parentEventIds(List.of("event-1")).build();
        when(mapper.toQueryFilter(children, "tenant-1", THREE_MONTHS_AGO, null)).thenReturn(ofEveryCustomer);

        // execution
        AuditEventQueryFilter filter = create(children);

        // verifications
        AuditEventQueryFilter ofThatCustomer = ofEveryCustomer.toBuilder().organizationIds(List.of("org-b")).build();
        assertThat(filter).isEqualTo(ofThatCustomer);
    }

    @ParameterizedTest
    @CsvSource({
            "2026-08-31T09:59:59.999Z, 2026-08-31T10:00:00Z",
            "2026-08-31T10:00:00.001Z, 2026-08-31T10:00:00.001Z"})
    void create_requestedStart_isNeverBeforeThreeMonthsAgo(Instant requested, Instant expected) {
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder().occurredFrom(requested).build();

        create(criteria);

        verify(mapper).toQueryFilter(criteria, "tenant-1", expected, null);
    }

    @Test
    void create_spacesAroundTheSearch_areDropped() {
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder().search(" printer\n").build();
        AuditEventSearch search = searchMatchingNames("printer");

        create(criteria);

        verify(mapper).toQueryFilter(criteria, "tenant-1", THREE_MONTHS_AGO, search);
    }

    @Test
    void create_controlCharacterAsTheSearch_isSearchedForAndNotDropped() {
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder().search("\u0001").build();
        AuditEventSearch search = searchMatchingNames("\u0001");

        create(criteria);

        verify(mapper).toQueryFilter(criteria, "tenant-1", THREE_MONTHS_AGO, search);
    }

    @Test
    void create_searchByAFullName_findsOnlyTheUserWithExactlyThisName() {
        User anna = User.builder().id("user-1").firstName("Anna").lastName("Smith").build();
        User joanna = User.builder().id("user-2").firstName("Joanna").lastName("Smith").build();
        User withoutName = User.builder().id("user-3").email("anna.smith@example.com").build();
        UserListFilter byWords = new UserListFilter(null, null, null, "anna smith");
        when(userRepository.findUsersPage(byWords, null, false, 100)).thenReturn(List.of(anna, joanna, withoutName));
        AuditEventFilterCriteria criteria = AuditEventFilterCriteria.builder().search("anna smith").build();
        AuditEventSearch search =
                AuditEventSearch.builder().text("anna smith").deviceIds(List.of()).userIds(List.of("user-1")).build();

        create(criteria);

        verify(mapper).toQueryFilter(criteria, "tenant-1", THREE_MONTHS_AGO, search);
    }

    private AuditEventSearch searchMatchingNames(String text) {
        when(machineRepository.findMachineIdsByName("tenant-1", text)).thenReturn(List.of("device-1"));
        return AuditEventSearch.builder().text(text).deviceIds(List.of("device-1")).userIds(List.of()).build();
    }

    private AuditEventQueryFilter create(AuditEventFilterCriteria criteria) {
        when(clock.now()).thenReturn(NOW);
        when(tenantIdProvider.getTenantId()).thenReturn("tenant-1");
        return factory.create(criteria);
    }

    private static void signInLimitedToOneCustomer() {
        AuthPrincipal principal = AuthPrincipal.builder().id("user-1").roles(List.of()).build();
        Access access = new Access.WithRole(PrincipalType.STAFF, BuiltInRole.READ_ONLY.getId(),
                BuiltInRole.READ_ONLY.getTemplateLevels(), CustomerScope.of(Set.of("org-b")));
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }
}
