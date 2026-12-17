package com.openframe.api.security;

import com.openframe.api.service.TimeEntryService;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.AccessRoleHierarchy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TimeEntryAccessTest {

    private static final String CALLER = "user-1";
    private static final String OTHER = "user-2";
    private static final String RAW_ENTRY = "entry-1";

    @Mock
    private TimeEntryService timeEntryService;

    private final RelayIdCodec codec = new RelayIdCodec();

    @Test
    void isAuthor_entryWrittenByCaller_true() {
        // setup
        when(timeEntryService.getTimeEntry(RAW_ENTRY)).thenReturn(Optional.of(entryBy(CALLER)));

        // execution
        boolean author = access().isAuthor(entryId(), caller(CALLER));

        // verifications
        assertThat(author).isTrue();
    }

    @Test
    void isAuthor_entryWrittenBySomeoneElse_false() {
        // setup
        when(timeEntryService.getTimeEntry(RAW_ENTRY)).thenReturn(Optional.of(entryBy(OTHER)));

        // execution
        boolean author = access().isAuthor(entryId(), caller(CALLER));

        // verifications
        assertThat(author).isFalse();
    }

    @Test
    void isAuthor_unknownEntry_false() {
        // setup
        when(timeEntryService.getTimeEntry(RAW_ENTRY)).thenReturn(Optional.empty());

        // execution
        boolean author = access().isAuthor(entryId(), caller(CALLER));

        // verifications
        assertThat(author).isFalse();
    }

    @Test
    void isAuthor_callerWithoutToken_falseWithoutLookup() {
        // setup
        Authentication notAPerson = new TestingAuthenticationToken("device", null, "AGENT");

        // execution
        boolean author = access().isAuthor(entryId(), notAPerson);

        // verifications
        assertThat(author).isFalse();
        verifyNoInteractions(timeEntryService);
    }

    @Test
    void isAuthor_noEntryIdOrNoCaller_false() {
        // execution
        boolean noId = access().isAuthor(null, caller(CALLER));
        boolean noCaller = access().isAuthor(entryId(), null);

        // verifications
        assertThat(noId).isFalse();
        assertThat(noCaller).isFalse();
        verifyNoInteractions(timeEntryService);
    }

    @Test
    void isSelf_callersOwnId_true() {
        // execution
        boolean self = access().isSelf(codec.encode(NodeType.USER, CALLER), caller(CALLER));

        // verifications
        assertThat(self).isTrue();
    }

    @Test
    void isSelf_someoneElsesId_false() {
        // execution
        boolean self = access().isSelf(codec.encode(NodeType.USER, OTHER), caller(CALLER));

        // verifications
        assertThat(self).isFalse();
    }

    @Test
    void isSelf_userIdClaimWinsOverSubject() {
        // setup
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("sub-1").claim("userId", CALLER).build();

        // execution
        boolean self = access().isSelf(codec.encode(NodeType.USER, CALLER), new JwtAuthenticationToken(jwt));

        // verifications
        assertThat(self).isTrue();
    }

    @Test
    void isSelf_noUserIdOrNotAPerson_false() {
        // setup
        Authentication notAPerson = new TestingAuthenticationToken("device", null, "AGENT");

        // execution
        boolean noUser = access().isSelf(null, caller(CALLER));
        boolean device = access().isSelf(codec.encode(NodeType.USER, CALLER), notAPerson);

        // verifications
        assertThat(noUser).isFalse();
        assertThat(device).isFalse();
    }

    @Test
    void changesEveryonesEntries_ownerAndAdminOnly() {
        // setup
        Authentication admin = new TestingAuthenticationToken("admin", null, "ADMIN");
        Authentication owner = new TestingAuthenticationToken("owner", null, "OWNER");
        Authentication manager = new TestingAuthenticationToken("tech", null, "STAFF", "TIME_ENTRIES_MANAGE");

        // execution
        boolean byAdmin = access().changesEveryonesEntries(admin);
        boolean byOwner = access().changesEveryonesEntries(owner);
        boolean byManager = access().changesEveryonesEntries(manager);

        // verifications
        assertThat(byAdmin).isTrue();
        assertThat(byOwner).isTrue();
        assertThat(byManager).isFalse();
    }

    @Test
    void isAuthorAndIsSelf_relayIdOfAnotherType_falseWithoutThrowing() {
        // setup
        String machineId = codec.encode(NodeType.MACHINE, CALLER);

        // execution
        boolean author = access().isAuthor(machineId, caller(CALLER));
        boolean self = access().isSelf(machineId, caller(CALLER));

        // verifications
        assertThat(author).isFalse();
        assertThat(self).isFalse();
        verifyNoInteractions(timeEntryService);
    }

    @Test
    void canCreate_manageForOneselfOnly_adminForAnyone() {
        // setup
        Authentication manager = withAuthorities(caller(CALLER), "TIME_ENTRIES_MANAGE");
        Authentication viewer = withAuthorities(caller(CALLER), "TIME_ENTRIES_VIEW");
        Authentication admin = withAuthorities(caller(CALLER), "ADMIN");
        String self = codec.encode(NodeType.USER, CALLER);
        String other = codec.encode(NodeType.USER, "user-2");

        // execution and verifications
        assertThat(access().canCreate(self, manager)).isTrue();
        assertThat(access().canCreate(other, manager)).isFalse();
        assertThat(access().canCreate(self, viewer)).isFalse();
        assertThat(access().canCreate(other, admin)).isTrue();
    }

    private static Authentication withAuthorities(Authentication token, String... authorities) {
        return new JwtAuthenticationToken(((JwtAuthenticationToken) token).getToken(),
                AuthorityUtils.createAuthorityList(authorities));
    }

    private TimeEntryAccess access() {
        return new TimeEntryAccess(timeEntryService, codec, new AccessCheck(AccessRoleHierarchy.create()));
    }

    private String entryId() {
        return codec.encode(NodeType.TIME_ENTRY, RAW_ENTRY);
    }

    @Test
    void deviceToken_isNeitherSelfNorAuthor() {
        // setup
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("machine-1")
                .claim("roles", List.of("AGENT")).build();
        Authentication device = new JwtAuthenticationToken(jwt);
        String machineAsUser = codec.encode(NodeType.USER, "machine-1");

        // execution
        boolean self = access().isSelf(machineAsUser, device);
        boolean author = access().isAuthor(entryId(), device);

        // verifications
        assertThat(self).isFalse();
        assertThat(author).isFalse();
        verifyNoInteractions(timeEntryService);
    }

    private static Authentication caller(String userId) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(userId).build();
        return new JwtAuthenticationToken(jwt);
    }

    private static TimeEntry entryBy(String userId) {
        TimeEntry entry = new TimeEntry();
        entry.setUserId(userId);
        return entry;
    }
}
