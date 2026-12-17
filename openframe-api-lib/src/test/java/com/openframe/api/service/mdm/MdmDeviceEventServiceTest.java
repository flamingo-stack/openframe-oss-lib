package com.openframe.api.service.mdm;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.mdm.MdmDeviceEvent;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.exception.DeviceNotFoundException;
import com.openframe.api.service.device.DeviceService;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.mdm.MdmDeviceEventEntry;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import com.openframe.data.document.user.User;
import com.openframe.data.repository.mdm.MdmDeviceEventRepository;
import com.openframe.data.repository.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MdmDeviceEventServiceTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String USER_ID = "user-1";
    private static final Instant AT = Instant.parse("2026-12-15T10:00:00Z");

    @Mock private DeviceService deviceService;
    @Mock private MdmDeviceEventRepository mdmDeviceEventRepository;
    @Mock private UserRepository userRepository;

    @Captor private ArgumentCaptor<Pageable> page;

    @InjectMocks
    private MdmDeviceEventService service;

    @Test
    void events_firstPage_givesThemNewestFirstWithTheTechniciansName() {
        // setup
        MdmDeviceEventEntry viewed = entry("evt-2", MdmDeviceEventType.RECOVERY_KEY_VIEWED, AT.plusSeconds(60), USER_ID);
        MdmDeviceEventEntry locked = entry("evt-1", MdmDeviceEventType.LOCKED, AT, null);
        when(mdmDeviceEventRepository.findByMachineId(eq(MACHINE_ID), page.capture()))
                .thenReturn(List.of(viewed, locked));
        User technician = User.builder().id(USER_ID).firstName("Kai").lastName("Novak").email("kai@example.com").build();
        when(userRepository.findAllById(Set.of(USER_ID))).thenReturn(List.of(technician));

        // execution
        GenericQueryResult<MdmDeviceEvent> result = service.events(MACHINE_ID, criteria(null, null));

        // verifications
        assertThat(result.getItems()).extracting(MdmDeviceEvent::getId).containsExactly("evt-2", "evt-1");
        MdmDeviceEvent first = result.getItems().getFirst();
        assertThat(first.getType()).isEqualTo(MdmDeviceEventType.RECOVERY_KEY_VIEWED);
        assertThat(first.getAt()).isEqualTo(AT.plusSeconds(60));
        assertThat(first.getBy()).isEqualTo("Kai Novak");
        assertThat(result.getItems().getLast().getBy()).isNull();
        PageInfo pageInfo = result.getPageInfo();
        assertThat(pageInfo.isHasNextPage()).isFalse();
        assertThat(pageInfo.isHasPreviousPage()).isFalse();
        assertThat(pageInfo.getStartCursor()).isEqualTo(CursorCodec.encode("evt-2"));
        assertThat(pageInfo.getEndCursor()).isEqualTo(CursorCodec.encode("evt-1"));
        assertThat(page.getValue().getPageSize()).isEqualTo(CursorPaginationCriteria.DEFAULT_PAGE_SIZE + 1);
        assertThat(page.getValue().getSort())
                .isEqualTo(Sort.by(Sort.Order.desc("at"), Sort.Order.desc("id")));
    }

    @Test
    void events_morePastThePage_givesThePageAndSaysThereIsMore() {
        // setup
        when(mdmDeviceEventRepository.findByMachineId(eq(MACHINE_ID), any(Pageable.class))).thenReturn(List.of(
                entry("evt-3", MdmDeviceEventType.UNLOCKED, AT.plusSeconds(120), null),
                entry("evt-2", MdmDeviceEventType.LOCKED, AT.plusSeconds(60), null),
                entry("evt-1", MdmDeviceEventType.LOCK_SENT, AT, null)));

        // execution
        GenericQueryResult<MdmDeviceEvent> result = service.events(MACHINE_ID, criteria(2, null));

        // verifications
        assertThat(result.getItems()).extracting(MdmDeviceEvent::getId).containsExactly("evt-3", "evt-2");
        assertThat(result.getPageInfo().isHasNextPage()).isTrue();
        assertThat(result.getPageInfo().getEndCursor()).isEqualTo(CursorCodec.encode("evt-2"));
        verifyNoInteractions(userRepository);
    }

    @Test
    void events_exactlyAPageOfEvents_givesThemAllAndSaysThereIsNoMore() {
        // setup
        when(mdmDeviceEventRepository.findByMachineId(eq(MACHINE_ID), any(Pageable.class))).thenReturn(List.of(
                entry("evt-2", MdmDeviceEventType.LOCKED, AT.plusSeconds(60), null),
                entry("evt-1", MdmDeviceEventType.LOCK_SENT, AT, null)));

        // execution
        GenericQueryResult<MdmDeviceEvent> result = service.events(MACHINE_ID, criteria(2, null));

        // verifications
        assertThat(result.getItems()).extracting(MdmDeviceEvent::getId).containsExactly("evt-2", "evt-1");
        assertThat(result.getPageInfo().isHasNextPage()).isFalse();
    }

    @Test
    void events_backwardPage_isRefusedWithoutReadingEvents() {
        // setup
        CursorPaginationCriteria backward = CursorPaginationCriteria.builder().limit(2).cursor("evt-2").backward(true).build();

        // execution / verifications
        assertThatThrownBy(() -> service.events(MACHINE_ID, backward)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(mdmDeviceEventRepository);
    }

    @Test
    void events_afterACursor_continuesFromThatEvent() {
        // setup
        MdmDeviceEventEntry cursor = entry("evt-2", MdmDeviceEventType.LOCKED, AT.plusSeconds(60), null);
        when(mdmDeviceEventRepository.findByIdAndMachineId("evt-2", MACHINE_ID)).thenReturn(Optional.of(cursor));
        when(mdmDeviceEventRepository.findByMachineIdBefore(eq(MACHINE_ID), eq(AT.plusSeconds(60)), eq("evt-2"),
                any(Pageable.class))).thenReturn(List.of(entry("evt-1", MdmDeviceEventType.LOCK_SENT, AT, null)));

        // execution
        GenericQueryResult<MdmDeviceEvent> result = service.events(MACHINE_ID, criteria(2, "evt-2"));

        // verifications
        assertThat(result.getItems()).extracting(MdmDeviceEvent::getId).containsExactly("evt-1");
        assertThat(result.getPageInfo().isHasNextPage()).isFalse();
        assertThat(result.getPageInfo().isHasPreviousPage()).isTrue();
    }

    @Test
    void events_cursorOfAnotherDevice_isRefused() {
        // setup
        when(mdmDeviceEventRepository.findByIdAndMachineId("evt-9", MACHINE_ID)).thenReturn(Optional.empty());

        // execution / verifications
        assertThatThrownBy(() -> service.events(MACHINE_ID, criteria(2, "evt-9")))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void events_noEvents_givesAnEmptyPage() {
        // setup
        when(mdmDeviceEventRepository.findByMachineId(eq(MACHINE_ID), any(Pageable.class))).thenReturn(List.of());

        // execution
        GenericQueryResult<MdmDeviceEvent> result = service.events(MACHINE_ID, criteria(null, null));

        // verifications
        assertThat(result.getItems()).isEmpty();
        assertThat(result.getPageInfo().getStartCursor()).isNull();
        assertThat(result.getPageInfo().getEndCursor()).isNull();
    }

    @Test
    void events_technicianGone_givesNoName() {
        // setup
        when(mdmDeviceEventRepository.findByMachineId(eq(MACHINE_ID), any(Pageable.class)))
                .thenReturn(List.of(entry("evt-1", MdmDeviceEventType.LOCK_SENT, AT, USER_ID)));
        when(userRepository.findAllById(Set.of(USER_ID))).thenReturn(List.of());

        // execution
        GenericQueryResult<MdmDeviceEvent> result = service.events(MACHINE_ID, criteria(null, null));

        // verifications
        assertThat(result.getItems().getFirst().getBy()).isNull();
    }

    @Test
    void events_unknownDevice_throwsNotFound() {
        // setup
        doThrow(new DeviceNotFoundException("Device not found: " + MACHINE_ID))
                .when(deviceService).verifyExists(MACHINE_ID);

        // execution / verifications
        assertThatThrownBy(() -> service.events(MACHINE_ID, criteria(null, null)))
                .isInstanceOf(DeviceNotFoundException.class);
        verifyNoInteractions(mdmDeviceEventRepository);
    }

    private static CursorPaginationCriteria criteria(Integer limit, String cursor) {
        return CursorPaginationCriteria.builder().limit(limit).cursor(cursor).build();
    }

    private static MdmDeviceEventEntry entry(String id, MdmDeviceEventType type, Instant at, String byUserId) {
        return MdmDeviceEventEntry.builder()
                .id(id)
                .tenantId("tenant-1")
                .machineId(MACHINE_ID)
                .type(type)
                .at(at)
                .byUserId(byUserId)
                .build();
    }
}
