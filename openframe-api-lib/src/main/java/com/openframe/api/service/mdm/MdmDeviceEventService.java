package com.openframe.api.service.mdm;

import com.openframe.api.dto.GenericQueryResult;
import com.openframe.api.dto.mdm.MdmDeviceEvent;
import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.service.device.DeviceService;
import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.mdm.MdmDeviceEventEntry;
import com.openframe.data.document.user.User;
import com.openframe.data.repository.mdm.MdmDeviceEventRepository;
import com.openframe.data.repository.user.UserRepository;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Validated
@RequiredArgsConstructor
public class MdmDeviceEventService {

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("at"), Sort.Order.desc("id"));

    private final DeviceService deviceService;
    private final MdmDeviceEventRepository mdmDeviceEventRepository;
    private final UserRepository userRepository;

    public GenericQueryResult<MdmDeviceEvent> events(@NotBlank String machineId,
                                                     @NotNull CursorPaginationCriteria pagination) {
        deviceService.verifyExists(machineId);
        CursorPaginationCriteria page = pagination.normalize();
        if (page.isBackward()) {
            throw new BadRequestException("Device events page forward only: use first and after");
        }
        int limit = page.getLimit();
        Pageable onePastThePage = PageRequest.of(0, limit + 1, NEWEST_FIRST);
        List<MdmDeviceEventEntry> found = page.hasCursor()
                ? after(machineId, page.getCursor(), onePastThePage)
                : mdmDeviceEventRepository.findByMachineId(machineId, onePastThePage);
        boolean hasNextPage = found.size() > limit;
        List<MdmDeviceEventEntry> events = hasNextPage ? found.subList(0, limit) : found;
        Map<String, String> names = namesOf(events);
        List<MdmDeviceEvent> items = events.stream().map(event -> toEvent(event, names)).toList();
        return GenericQueryResult.<MdmDeviceEvent>builder()
                .items(items)
                .pageInfo(pageInfo(items, hasNextPage, page.hasCursor()))
                .build();
    }

    private List<MdmDeviceEventEntry> after(String machineId, String cursor, Pageable onePastThePage) {
        MdmDeviceEventEntry last = mdmDeviceEventRepository.findByIdAndMachineId(cursor, machineId)
                .orElseThrow(() -> new BadRequestException("Not an event of this device: " + cursor));
        return mdmDeviceEventRepository.findByMachineIdBefore(machineId, last.getAt(), last.getId(), onePastThePage);
    }

    private Map<String, String> namesOf(List<MdmDeviceEventEntry> events) {
        Set<String> userIds = events.stream()
                .map(MdmDeviceEventEntry::getByUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return userRepository.findAllById(userIds).stream()
                .collect(Collectors.toMap(User::getId, User::nameOrEmail, (first, second) -> first));
    }

    private static MdmDeviceEvent toEvent(MdmDeviceEventEntry event, Map<String, String> names) {
        String byUserId = event.getByUserId();
        String by = byUserId == null ? null : names.get(byUserId);
        return MdmDeviceEvent.builder()
                .id(event.getId())
                .type(event.getType())
                .at(event.getAt())
                .by(by)
                .detail(event.getDetail())
                .build();
    }

    private static PageInfo pageInfo(List<MdmDeviceEvent> items, boolean hasNextPage, boolean hasPreviousPage) {
        Function<MdmDeviceEvent, String> cursor = event -> CursorCodec.encode(event.getId());
        return PageInfo.builder()
                .hasNextPage(hasNextPage)
                .hasPreviousPage(hasPreviousPage)
                .startCursor(items.isEmpty() ? null : cursor.apply(items.getFirst()))
                .endCursor(items.isEmpty() ? null : cursor.apply(items.getLast()))
                .build();
    }
}
