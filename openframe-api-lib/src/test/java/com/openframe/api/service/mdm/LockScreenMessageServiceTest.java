package com.openframe.api.service.mdm;

import com.openframe.api.dto.mdm.OrganizationLockScreenMessage;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.LockScreenMessage;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.organization.OrganizationStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.mdm.LockScreenMessageRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.TenantIdProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static com.openframe.api.service.mdm.LockScreenMessageService.DEFAULT_LOCK_SCREEN_MESSAGE;
import static com.openframe.api.service.mdm.LockScreenMessageService.DEFAULT_MAC_LOCK_SCREEN_MESSAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LockScreenMessageServiceTest {

    private static final String TENANT_ID = "tenant-1";
    private static final String ORGANIZATION_ID = "org-northwind";
    private static final String USER_ID = "user-1";
    private static final String MESSAGE = "Call IT on +1 555 0142";

    @Mock private LockScreenMessageRepository lockScreenMessageRepository;
    @Mock private OrganizationRepository organizationRepository;
    @Mock private TenantIdProvider tenantIdProvider;

    @Captor private ArgumentCaptor<LockScreenMessage> saved;

    @InjectMocks
    private LockScreenMessageService service;

    @Test
    void getLockScreenMessage_neverSet_givesTheDefault() {
        // setup
        givenOrganization(OrganizationStatus.ACTIVE);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(lockScreenMessageRepository.findByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution
        OrganizationLockScreenMessage result = service.getLockScreenMessage(ORGANIZATION_ID);

        // verifications
        assertThat(result.getOrganizationId()).isEqualTo(ORGANIZATION_ID);
        assertThat(result.getMessage()).isNull();
        assertThat(result.getEffectiveMessage()).isEqualTo(DEFAULT_LOCK_SCREEN_MESSAGE);
        assertThat(result.getUpdatedBy()).isNull();
        assertThat(result.getUpdatedAt()).isNull();
    }

    @Test
    void getLockScreenMessage_ownMessage_givesItAsTheEffectiveOne() {
        // setup
        Instant updatedAt = Instant.parse("2026-12-15T10:00:00Z");
        givenOrganization(OrganizationStatus.ACTIVE);
        givenSaved(MESSAGE, updatedAt);

        // execution
        OrganizationLockScreenMessage result = service.getLockScreenMessage(ORGANIZATION_ID);

        // verifications
        assertThat(result.getMessage()).isEqualTo(MESSAGE);
        assertThat(result.getEffectiveMessage()).isEqualTo(MESSAGE);
        assertThat(result.getUpdatedBy()).isEqualTo(USER_ID);
        assertThat(result.getUpdatedAt()).isEqualTo(updatedAt);
    }

    @Test
    void getLockScreenMessage_resetToTheDefault_stillSaysWhoResetIt() {
        // setup
        Instant updatedAt = Instant.parse("2026-12-15T10:00:00Z");
        givenOrganization(OrganizationStatus.ACTIVE);
        givenSaved(null, updatedAt);

        // execution
        OrganizationLockScreenMessage result = service.getLockScreenMessage(ORGANIZATION_ID);

        // verifications
        assertThat(result.getMessage()).isNull();
        assertThat(result.getEffectiveMessage()).isEqualTo(DEFAULT_LOCK_SCREEN_MESSAGE);
        assertThat(result.getUpdatedBy()).isEqualTo(USER_ID);
    }

    @Test
    void getLockScreenMessage_unknownOrganization_throwsNotFound() {
        // setup
        when(organizationRepository.findByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution / verifications
        assertThatThrownBy(() -> service.getLockScreenMessage(ORGANIZATION_ID)).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(lockScreenMessageRepository);
    }

    @Test
    void getLockScreenMessage_deletedOrganization_throwsNotFound() {
        // setup
        givenOrganization(OrganizationStatus.DELETED);

        // execution / verifications
        assertThatThrownBy(() -> service.getLockScreenMessage(ORGANIZATION_ID)).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(lockScreenMessageRepository);
    }

    @Test
    void setLockScreenMessage_firstTime_savesItForTheTenant() {
        // setup
        givenOrganization(OrganizationStatus.ACTIVE);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(lockScreenMessageRepository.findByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());
        when(lockScreenMessageRepository.save(saved.capture())).thenAnswer(invocation -> invocation.getArgument(0));

        // execution
        OrganizationLockScreenMessage result = service.setLockScreenMessage(ORGANIZATION_ID, "Call IT\r\nnow", USER_ID);

        // verifications
        LockScreenMessage stored = saved.getValue();
        assertThat(stored.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(stored.getOrganizationId()).isEqualTo(ORGANIZATION_ID);
        assertThat(stored.getMessage()).isEqualTo("Call IT\nnow");
        assertThat(stored.getUpdatedBy()).isEqualTo(USER_ID);
        assertThat(stored.getUpdatedAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
        assertThat(result.getEffectiveMessage()).isEqualTo("Call IT\nnow");
    }

    @Test
    void setLockScreenMessage_archivedOrganization_isSaved() {
        // setup
        givenOrganization(OrganizationStatus.ARCHIVED);
        givenSaved(MESSAGE, Instant.parse("2026-12-15T10:00:00Z"));
        when(lockScreenMessageRepository.save(saved.capture())).thenAnswer(invocation -> invocation.getArgument(0));

        // execution
        service.setLockScreenMessage(ORGANIZATION_ID, "New text", USER_ID);

        // verifications
        assertThat(saved.getValue().getMessage()).isEqualTo("New text");
    }

    @Test
    void setLockScreenMessage_empty_goesBackToTheDefaultAndKeepsWhoDidIt() {
        // setup
        givenOrganization(OrganizationStatus.ACTIVE);
        givenSaved(MESSAGE, Instant.parse("2026-12-15T10:00:00Z"));
        when(lockScreenMessageRepository.save(saved.capture())).thenAnswer(invocation -> invocation.getArgument(0));

        // execution
        OrganizationLockScreenMessage result = service.setLockScreenMessage(ORGANIZATION_ID, "", "user-2");

        // verifications
        assertThat(saved.getValue().getMessage()).isNull();
        assertThat(result.getMessage()).isNull();
        assertThat(result.getEffectiveMessage()).isEqualTo(DEFAULT_LOCK_SCREEN_MESSAGE);
        assertThat(result.getUpdatedBy()).isEqualTo("user-2");
    }

    @Test
    void setLockScreenMessage_tooLong_refusedBeforeLookingUp() {
        // setup
        String tooLong = "x".repeat(LockScreenMessageText.MAX_LENGTH + 1);

        // execution / verifications
        assertThatThrownBy(() -> service.setLockScreenMessage(ORGANIZATION_ID, tooLong, USER_ID))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(organizationRepository, lockScreenMessageRepository);
    }

    @Test
    void setLockScreenMessage_unknownOrganization_throwsNotFound() {
        // setup
        when(organizationRepository.findByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution / verifications
        assertThatThrownBy(() -> service.setLockScreenMessage(ORGANIZATION_ID, MESSAGE, USER_ID))
                .isInstanceOf(NotFoundException.class);
        verify(lockScreenMessageRepository, never()).save(any());
    }

    @Test
    void setLockScreenMessage_savedMeanwhile_throwsConflict() {
        // setup
        givenOrganization(OrganizationStatus.ACTIVE);
        givenSaved(MESSAGE, Instant.parse("2026-12-15T10:00:00Z"));
        when(lockScreenMessageRepository.save(any())).thenThrow(new OptimisticLockingFailureException("version"));

        // execution / verifications
        assertThatThrownBy(() -> service.setLockScreenMessage(ORGANIZATION_ID, "New text", USER_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage(LockScreenMessageService.CHANGED_MEANWHILE);
    }

    @Test
    void setLockScreenMessage_firstSavedMeanwhile_throwsConflict() {
        // setup
        givenOrganization(OrganizationStatus.ACTIVE);
        when(tenantIdProvider.getTenantId()).thenReturn(TENANT_ID);
        when(lockScreenMessageRepository.findByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());
        when(lockScreenMessageRepository.save(any())).thenThrow(new DuplicateKeyException("tenant_organization_idx"));

        // execution / verifications
        assertThatThrownBy(() -> service.setLockScreenMessage(ORGANIZATION_ID, "New text", USER_ID))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void lockScreenMessageOf_organizationWithItsOwnMessage_givesIt() {
        // setup
        givenSaved(MESSAGE, Instant.parse("2026-12-15T10:00:00Z"));

        // execution / verifications
        assertThat(service.lockScreenMessageOf(machineOf(ORGANIZATION_ID))).isEqualTo(MESSAGE);
    }

    @Test
    void lockScreenMessageOf_organizationReset_givesTheDefault() {
        // setup
        givenSaved(null, Instant.parse("2026-12-15T10:00:00Z"));

        // execution / verifications
        assertThat(service.lockScreenMessageOf(machineOf(ORGANIZATION_ID))).isEqualTo(DEFAULT_LOCK_SCREEN_MESSAGE);
    }

    @Test
    void lockScreenMessageOf_organizationNeverSetIt_givesTheDefault() {
        // setup
        when(lockScreenMessageRepository.findByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution / verifications
        assertThat(service.lockScreenMessageOf(machineOf(ORGANIZATION_ID))).isEqualTo(DEFAULT_LOCK_SCREEN_MESSAGE);
    }

    @Test
    void lockScreenMessageOf_machineWithoutOrganization_givesTheDefaultWithoutLookingUp() {
        // execution / verifications
        assertThat(service.lockScreenMessageOf(machineOf(null))).isEqualTo(DEFAULT_LOCK_SCREEN_MESSAGE);
        verifyNoInteractions(lockScreenMessageRepository);
    }

    @Test
    void lockScreenMessageOf_macWithoutAnOwnMessage_givesTheDefaultThatNamesThePin() {
        // setup
        Machine withoutOrganization = machineOf(null);
        withoutOrganization.setOsType(OsType.MAC_OS);
        Machine neverSet = machineOf(ORGANIZATION_ID);
        neverSet.setOsType(OsType.MAC_OS);
        when(lockScreenMessageRepository.findByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.empty());

        // execution / verifications
        assertThat(service.lockScreenMessageOf(withoutOrganization)).isEqualTo(DEFAULT_MAC_LOCK_SCREEN_MESSAGE);
        assertThat(service.lockScreenMessageOf(neverSet)).isEqualTo(DEFAULT_MAC_LOCK_SCREEN_MESSAGE)
                .contains("PIN").doesNotContain("BitLocker");
    }

    @Test
    void lockScreenMessageOf_macOfAnOrganizationWithItsOwnMessage_givesIt() {
        // setup
        Machine mac = machineOf(ORGANIZATION_ID);
        mac.setOsType(OsType.MAC_OS);
        givenSaved(MESSAGE, Instant.now());

        // execution / verifications
        assertThat(service.lockScreenMessageOf(mac)).isEqualTo(MESSAGE);
    }

    private void givenOrganization(OrganizationStatus status) {
        Organization organization = Organization.builder().organizationId(ORGANIZATION_ID).status(status).build();
        when(organizationRepository.findByOrganizationId(ORGANIZATION_ID)).thenReturn(Optional.of(organization));
    }

    private void givenSaved(String message, Instant updatedAt) {
        LockScreenMessage lockScreenMessage = LockScreenMessage.builder()
                .id("lsm-1")
                .tenantId(TENANT_ID)
                .organizationId(ORGANIZATION_ID)
                .message(message)
                .updatedBy(USER_ID)
                .updatedAt(updatedAt)
                .version(1L)
                .build();
        when(lockScreenMessageRepository.findByOrganizationId(ORGANIZATION_ID))
                .thenReturn(Optional.of(lockScreenMessage));
    }

    private static Machine machineOf(String organizationId) {
        Machine machine = new Machine();
        machine.setMachineId("machine-1");
        machine.setOrganizationId(organizationId);
        return machine;
    }
}
