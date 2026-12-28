package com.openframe.client.service.rmm;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.TelemetryStatus;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceLocalTimeDispatchStatus;
import com.openframe.data.document.rmm.schedule.ScheduleLocalMachineTimeDispatch;
import com.openframe.data.document.rmm.schedule.ScheduleOfflineBehavior;
import com.openframe.data.document.rmm.schedule.ScheduleScript;
import com.openframe.data.document.rmm.schedule.ScheduleScriptTrigger;
import com.openframe.data.document.rmm.schedule.ScheduleTimeReference;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.ScheduleDeviceLocalDispatchRepository;
import com.openframe.data.repository.rmm.ScriptScheduleRepository;
import com.openframe.data.service.rmm.ScheduleDeviceTargetResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.apache.commons.lang3.StringUtils.isBlank;

@Service
@RequiredArgsConstructor
@Slf4j
public class DeviceLocalScheduleService {

    private final ScriptScheduleRepository scheduleRepository;
    private final ScheduleDeviceTargetResolver targetResolver;
    private final MachineRepository machineRepository;
    private final ScheduleDeviceLocalDispatchRepository dispatchRepository;
    private final ScheduleFireDispatcher fireDispatcher;
    private final DeliveryRouter deliveryRouter;
    private final AgentAudit agentAudit;

    @Value("${openframe.rmm.schedule.device-local.catchup-seconds}")
    private long catchupSeconds;

    public void runDueDeviceLocalSchedules(Instant now) {
        List<ScheduleScript> schedules = scheduleRepository.findByStatusAndTriggerAndTimeReference(
                ScriptStatus.ACTIVE, ScheduleScriptTrigger.DATE_TIME, ScheduleTimeReference.DEVICE_LOCAL);
        if (schedules.isEmpty()) {
            log.debug("No active device-local schedules");
            return;
        }

        log.debug("Evaluating {} device-local schedule(s)", schedules.size());
        schedules.forEach(schedule -> evaluate(schedule, now));
    }

    private void evaluate(ScheduleScript schedule, Instant now) {
        try {
            evaluateSchedule(schedule, now);
        } catch (Exception e) {
            log.error("Device-local schedule evaluation failed scheduleId={} tenantId={}", schedule.getId(), schedule.getTenantId(), e);
        }
    }

    private void evaluateSchedule(ScheduleScript schedule, Instant now) {
        Instant startAt = schedule.getStartAt();
        if (startAt == null) {
            log.warn("DEVICE_LOCAL schedule scheduleId={} has no startAt (wall-clock) — skipping", schedule.getId());
            return;
        }

        List<String> targets = targetResolver.resolveTargetMachineIds(schedule);
        if (targets == null || targets.isEmpty()) {
            return;
        }

        Map<String, ScheduleLocalMachineTimeDispatch> sentinelByMachine = dispatchRepository
                .findByScheduleIdAndMachineIdIn(schedule.getId(), targets).stream()
                .collect(Collectors.toMap(ScheduleLocalMachineTimeDispatch::getMachineId, Function.identity(), (a, b) -> a));

        Map<String, Machine> machinesById = machineRepository
                .findByTenantIdAndMachineIdIn(schedule.getTenantId(), new HashSet<>(targets)).stream()
                .collect(Collectors.toMap(Machine::getMachineId, Function.identity(), (a, b) -> a));

        LocalDateTime startWallClock = LocalDateTime.ofInstant(startAt, ZoneOffset.UTC);
        Long repeat = schedule.getRepeat();
        long window = fireWindowSeconds(schedule);

        for (String machineId : targets) {
            Machine machine = machinesById.get(machineId);
            if (machine == null) {
                continue;
            }
            ScheduleLocalMachineTimeDispatch sentinel = sentinelByMachine.get(machineId);
            if (machine.getTelemetryStatus() == TelemetryStatus.ONLINE) {
                evaluateOnline(schedule, machine, startWallClock, repeat, now, sentinel, window);
            } else {
                evaluateOffline(schedule, machine, startWallClock, repeat, now, sentinel, window);
            }
        }
    }

    private void evaluateOnline(ScheduleScript schedule, Machine machine, LocalDateTime startWallClock, Long repeat,
                                Instant now, ScheduleLocalMachineTimeDispatch sentinel, long window) {
        String machineId = machine.getMachineId();

        if (repeat == null && DeviceLocalOccurrence.isHandled(sentinel)) {
            return;
        }

        String zoneId = machine.getTimezone();
        if (isBlank(zoneId)) {
            log.info("DEVICE_LOCAL scheduleId={} machineId={} has no reported timezone yet — skipping this tick", schedule.getId(), machineId);
            return;
        }

        ZoneId zone = parseZone(schedule, machineId, zoneId);
        if (zone == null) {
            return;
        }

        LocalDateTime occurrence = DeviceLocalOccurrence.currentDueOccurrence(startWallClock, repeat, zone, now);
        if (occurrence == null) {
            return;
        }
        Instant occurrenceAt = occurrence.toInstant(ZoneOffset.UTC);
        if (DeviceLocalOccurrence.isAlreadyHandled(sentinel, occurrenceAt)) {
            return;
        }

        Instant fireAt = occurrence.atZone(zone).toInstant();
        if (now.isAfter(fireAt.plusSeconds(window))) {
            record(schedule, machineId, occurrenceAt, now, ScheduleDeviceLocalTimeDispatchStatus.MISSED, sentinel);
            log.warn("DEVICE_LOCAL scheduleId={} machineId={} occurrence fireAt={} past the fire window ({}s) at "
                    + "now={} — marked MISSED, advancing", schedule.getId(), machineId, fireAt, window, now);
            return;
        }

        if (!record(schedule, machineId, occurrenceAt, now, ScheduleDeviceLocalTimeDispatchStatus.FIRED, sentinel)) {
            return;
        }
        fireDispatcher.dispatch(schedule, List.of(machineId), now);
        log.info("Dispatched DEVICE_LOCAL scheduleId={} machineId={} zone={} fireAt={}",
                schedule.getId(), machineId, zone, fireAt);
    }

    private void evaluateOffline(ScheduleScript schedule, Machine machine, LocalDateTime startWallClock, Long repeat,
                                 Instant now, ScheduleLocalMachineTimeDispatch sentinel, long window) {
        if (repeat == null && DeviceLocalOccurrence.isHandled(sentinel)) {
            return;
        }
        String machineId = machine.getMachineId();
        String zoneId = machine.getTimezone();

        if (isBlank(zoneId)) {
            if (repeat == null) {
                Instant occurrenceAt = startWallClock.toInstant(ZoneOffset.UTC);
                if (!DeviceLocalOccurrence.isAlreadyHandled(sentinel, occurrenceAt)
                        && now.isAfter(DeviceLocalOccurrence.latestPossibleFireAt(startWallClock, null).plusSeconds(window))) {
                    recordMissedWhileOffline(schedule, machineId, occurrenceAt, now, sentinel);
                    log.warn("DEVICE_LOCAL scheduleId={} machineId={} offline with no known timezone past its run "
                            + "window — marked MISSED", schedule.getId(), machineId);
                }
            }
            return;
        }

        ZoneId zone = parseZone(schedule, machineId, zoneId);
        if (zone == null) {
            return;
        }
        LocalDateTime occurrence = DeviceLocalOccurrence.currentDueOccurrence(startWallClock, repeat, zone, now);
        if (occurrence == null) {
            return;
        }
        Instant occurrenceAt = occurrence.toInstant(ZoneOffset.UTC);
        if (DeviceLocalOccurrence.isAlreadyHandled(sentinel, occurrenceAt)) {
            return;
        }

        Instant fireAt = occurrence.atZone(zone).toInstant();
        if (schedule.getOfflineBehavior() == ScheduleOfflineBehavior.RETRY_ON_RECONNECT) {
            Instant reconnectDeadline = fireAt.plusSeconds(window);
            if (!now.isAfter(reconnectDeadline)) {
                holdUntil(schedule, machineId, now, reconnectDeadline, occurrenceAt, sentinel);
                return;
            }
            // Reconnect window already elapsed while the device stayed offline — give up on this occurrence.
        }
        recordMissedWhileOffline(schedule, machineId, occurrenceAt, now, sentinel);
        log.warn("DEVICE_LOCAL scheduleId={} machineId={} offline at occurrence fireAt={} (offlineBehavior={}) "
                + "— marked MISSED, advancing", schedule.getId(), machineId, fireAt, schedule.getOfflineBehavior());
    }

    private void recordMissedWhileOffline(ScheduleScript schedule, String machineId, Instant occurrenceAt, Instant now,
                                          ScheduleLocalMachineTimeDispatch sentinel) {
        if (record(schedule, machineId, occurrenceAt, now, ScheduleDeviceLocalTimeDispatchStatus.MISSED, sentinel)) {
            agentAudit.recordScheduleMissed(schedule, List.of(machineId));
        }
    }

    // the batch waits for the machine on its route when the route holds it; on the route before the engine it is
    // held here, the way it was, until that route is gone
    private void holdUntil(ScheduleScript schedule, String machineId, Instant now, Instant reconnectDeadline,
                           Instant occurrenceAt, ScheduleLocalMachineTimeDispatch sentinel) {
        if (deliveryRouter.holdsForOfflineMachine(DeliveryType.SCRIPT_SCHEDULE, machineId)) {
            if (!record(schedule, machineId, occurrenceAt, now, ScheduleDeviceLocalTimeDispatchStatus.FIRED, sentinel)) {
                return;
            }
            fireDispatcher.dispatchHeldUntil(schedule, machineId, now, reconnectDeadline);
            log.info("DEVICE_LOCAL scheduleId={} machineId={} offline at its occurrence — the batch waits on its route "
                    + "until {}", schedule.getId(), machineId, reconnectDeadline);
            return;
        }
        fireDispatcher.armReconnectRetry(schedule, machineId, now, reconnectDeadline);
        record(schedule, machineId, occurrenceAt, now, ScheduleDeviceLocalTimeDispatchStatus.ARMED_FOR_RECONNECT, sentinel);
        log.info("DEVICE_LOCAL scheduleId={} machineId={} offline at its occurrence — armed reconnect-retry until {}",
                schedule.getId(), machineId, reconnectDeadline);
    }

    private long fireWindowSeconds(ScheduleScript schedule) {
        if (schedule.getOfflineBehavior() == ScheduleOfflineBehavior.RETRY_ON_RECONNECT
                && schedule.getReconnectWindowSeconds() != null && schedule.getReconnectWindowSeconds() > 0) {
            return schedule.getReconnectWindowSeconds();
        }
        return catchupSeconds;
    }

    private ZoneId parseZone(ScheduleScript schedule, String machineId, String zoneId) {
        ZoneId zone = DeviceLocalOccurrence.parseZone(zoneId);
        if (zone == null) {
            log.warn("DEVICE_LOCAL scheduleId={} machineId={} has invalid stored timezone '{}' — skipping",
                    schedule.getId(), machineId, zoneId);
        }
        return zone;
    }

    private boolean record(ScheduleScript schedule, String machineId, Instant occurrenceAt, Instant now,
                           ScheduleDeviceLocalTimeDispatchStatus status, ScheduleLocalMachineTimeDispatch existing) {
        ScheduleLocalMachineTimeDispatch row = existing != null ? existing
                : ScheduleLocalMachineTimeDispatch.builder()
                        .tenantId(schedule.getTenantId())
                        .scheduleId(schedule.getId())
                        .machineId(machineId)
                        .build();
        row.setLastOccurrenceAt(occurrenceAt);
        row.setFiredAt(now);
        row.setStatus(status);
        try {
            dispatchRepository.save(row);
            return true;
        } catch (DuplicateKeyException raced) {
            log.debug("DEVICE_LOCAL sentinel written concurrently for scheduleId={} machineId={} — skipping",
                    schedule.getId(), machineId);
            return false;
        }
    }
}
