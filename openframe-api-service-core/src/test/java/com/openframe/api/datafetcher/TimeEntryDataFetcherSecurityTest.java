package com.openframe.api.datafetcher;

import com.openframe.api.dto.timetracking.CreateTimeEntryInput;
import com.openframe.api.dto.timetracking.UpdateTimeEntryInput;
import com.openframe.api.security.TimeEntryAccess;
import com.openframe.api.service.TimeEntryService;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.AccessSecurityConfiguration;
import com.openframe.security.access.Permissions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The time entry mutations through Spring method security: with Time entries Manage a person changes only their
 * own entries, the Owner and Admins change anyone's; View alone logs nothing; anyone else is refused before the
 * service runs.
 */
@SpringBootTest(
        classes = TimeEntryDataFetcherSecurityTest.TimeEntryApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class TimeEntryDataFetcherSecurityTest {

    private static final String CALLER = "user-1";
    private static final String OTHER = "user-2";
    private static final String OWN_ENTRY = "entry-own";
    private static final String OTHERS_ENTRY = "entry-other";
    private static final RelayIdCodec CODEC = new RelayIdCodec();

    /** A person who manages their own time entries (a Technician in enforce). */
    private static final String[] PERSON = {"STAFF", Permissions.TIME_ENTRIES_MANAGE};

    @MockitoBean private TimeEntryService timeEntryService;
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS) private AuditedMethodRunner auditedMethodRunner;

    @Autowired private TimeEntryDataFetcher fetcher;

    @BeforeEach
    void entries() {
        when(timeEntryService.getTimeEntry(OWN_ENTRY)).thenReturn(Optional.of(entryBy(CALLER)));
        when(timeEntryService.getTimeEntry(OTHERS_ENTRY)).thenReturn(Optional.of(entryBy(OTHER)));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void createTimeEntry_forThemselves_allowed() {
        signIn(PERSON);

        Throwable thrown = catchThrowable(() -> fetcher.createTimeEntry(createFor(CALLER)));

        assertThat(thrown).isNull();
        verify(timeEntryService).createTimeEntry(anyString(), any());
    }

    @Test
    void createTimeEntry_forSomeoneElse_refused() {
        signIn(PERSON);

        Throwable thrown = catchThrowable(() -> fetcher.createTimeEntry(createFor(OTHER)));

        assertThat(thrown).isInstanceOf(AccessDeniedException.class);
        verify(timeEntryService, never()).createTimeEntry(anyString(), any());
    }

    @Test
    void createTimeEntry_forSomeoneElseAsAdmin_allowed() {
        signIn("ADMIN");

        Throwable thrown = catchThrowable(() -> fetcher.createTimeEntry(createFor(OTHER)));

        assertThat(thrown).isNull();
    }

    @Test
    void createTimeEntry_forSomeoneElseAsOwner_allowed() {
        signIn("OWNER");

        Throwable thrown = catchThrowable(() -> fetcher.createTimeEntry(createFor(OTHER)));

        assertThat(thrown).isNull();
    }

    @Test
    void updateTimeEntry_ownEntryKeptOwn_allowed() {
        signIn(PERSON);

        Throwable keepsUser = catchThrowable(() -> fetcher.updateTimeEntry(update(OWN_ENTRY, null)));
        Throwable namesSelf = catchThrowable(() -> fetcher.updateTimeEntry(update(OWN_ENTRY, CALLER)));

        assertThat(keepsUser).isNull();
        assertThat(namesSelf).isNull();
    }

    @Test
    void updateTimeEntry_ownEntryMovedToSomeoneElse_refused() {
        signIn(PERSON);

        Throwable thrown = catchThrowable(() -> fetcher.updateTimeEntry(update(OWN_ENTRY, OTHER)));

        assertThat(thrown).isInstanceOf(AccessDeniedException.class);
        verify(timeEntryService, never()).updateTimeEntry(anyString(), any());
    }

    @Test
    void updateTimeEntry_someoneElsesEntry_refused() {
        signIn(PERSON);

        Throwable thrown = catchThrowable(() -> fetcher.updateTimeEntry(update(OTHERS_ENTRY, null)));

        assertThat(thrown).isInstanceOf(AccessDeniedException.class);
        verify(timeEntryService, never()).updateTimeEntry(anyString(), any());
    }

    @Test
    void updateTimeEntry_someoneElsesEntryAsAdmin_allowed() {
        signIn("ADMIN");

        Throwable thrown = catchThrowable(() -> fetcher.updateTimeEntry(update(OTHERS_ENTRY, OTHER)));

        assertThat(thrown).isNull();
    }

    @Test
    void unlinkAndDelete_ownEntry_allowed() {
        signIn(PERSON);

        Throwable unlink = catchThrowable(() -> fetcher.unlinkTicketFromTimeEntry(entryId(OWN_ENTRY)));
        Throwable delete = catchThrowable(() -> fetcher.deleteTimeEntry(entryId(OWN_ENTRY)));

        assertThat(unlink).isNull();
        assertThat(delete).isNull();
    }

    @Test
    void unlinkAndDelete_someoneElsesEntry_refused() {
        signIn(PERSON);

        Throwable unlink = catchThrowable(() -> fetcher.unlinkTicketFromTimeEntry(entryId(OTHERS_ENTRY)));
        Throwable delete = catchThrowable(() -> fetcher.deleteTimeEntry(entryId(OTHERS_ENTRY)));

        assertThat(unlink).isInstanceOf(AccessDeniedException.class);
        assertThat(delete).isInstanceOf(AccessDeniedException.class);
        verify(timeEntryService, never()).unlinkTicketFromTimeEntry(anyString(), anyString());
        verify(timeEntryService, never()).deleteTimeEntry(anyString(), anyString());
    }

    @Test
    void unlinkAndDelete_someoneElsesEntryAsAdmin_allowed() {
        signIn("ADMIN");

        Throwable unlink = catchThrowable(() -> fetcher.unlinkTicketFromTimeEntry(entryId(OTHERS_ENTRY)));
        Throwable delete = catchThrowable(() -> fetcher.deleteTimeEntry(entryId(OTHERS_ENTRY)));

        assertThat(unlink).isNull();
        assertThat(delete).isNull();
    }

    @Test
    void ownEntry_personWithoutTimeEntries_refused() {
        signIn("STAFF", Permissions.TICKETS_MANAGE);

        Throwable create = catchThrowable(() -> fetcher.createTimeEntry(createFor(CALLER)));
        Throwable delete = catchThrowable(() -> fetcher.deleteTimeEntry(entryId(OWN_ENTRY)));

        assertThat(create).isInstanceOf(AccessDeniedException.class);
        assertThat(delete).isInstanceOf(AccessDeniedException.class);
        verify(timeEntryService, never()).createTimeEntry(anyString(), any());
    }

    @Test
    void ownEntry_timeEntriesViewOnly_refused() {
        signIn("STAFF", Permissions.TIME_ENTRIES_VIEW);

        Throwable create = catchThrowable(() -> fetcher.createTimeEntry(createFor(CALLER)));
        Throwable delete = catchThrowable(() -> fetcher.deleteTimeEntry(entryId(OWN_ENTRY)));

        assertThat(create).isInstanceOf(AccessDeniedException.class);
        assertThat(delete).isInstanceOf(AccessDeniedException.class);
        verify(timeEntryService, never()).createTimeEntry(anyString(), any());
    }

    @Test
    void createTimeEntry_deviceTokenForItsOwnMachineId_refused() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("machine-1")
                .claim("roles", List.of("AGENT")).build();
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("AGENT")));

        Throwable create = catchThrowable(() -> fetcher.createTimeEntry(createFor("machine-1")));

        assertThat(create).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(timeEntryService);
    }

    @Test
    void anyMutation_deviceToken_refused() {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("machine-1").build();
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList("AGENT")));

        Throwable create = catchThrowable(() -> fetcher.createTimeEntry(createFor(OTHER)));
        Throwable delete = catchThrowable(() -> fetcher.deleteTimeEntry(entryId(OTHERS_ENTRY)));

        assertThat(create).isInstanceOf(AccessDeniedException.class);
        assertThat(delete).isInstanceOf(AccessDeniedException.class);
    }

    private static void signIn(String... authorities) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(CALLER).build();
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(authorities)));
    }

    private static CreateTimeEntryInput createFor(String userId) {
        CreateTimeEntryInput input = new CreateTimeEntryInput();
        input.setUserId(CODEC.encode(NodeType.USER, userId));
        input.setNotes("work");
        input.setDurationSeconds(60);
        return input;
    }

    private static UpdateTimeEntryInput update(String rawEntryId, String userId) {
        UpdateTimeEntryInput input = new UpdateTimeEntryInput();
        input.setId(entryId(rawEntryId));
        input.setUserId(userId == null ? null : CODEC.encode(NodeType.USER, userId));
        return input;
    }

    private static String entryId(String rawId) {
        return CODEC.encode(NodeType.TIME_ENTRY, rawId);
    }

    private static TimeEntry entryBy(String userId) {
        TimeEntry entry = new TimeEntry();
        entry.setUserId(userId);
        return entry;
    }

    /** The fetcher and the access bean, with method security and the access role hierarchy on. */
    @SpringBootConfiguration
    @EnableMethodSecurity
    @Import({TimeEntryDataFetcher.class, TimeEntryAccess.class, AccessSecurityConfiguration.class})
    static class TimeEntryApp {

        @Bean
        RelayIdCodec relayIdCodec() {
            return CODEC;
        }
    }
}
