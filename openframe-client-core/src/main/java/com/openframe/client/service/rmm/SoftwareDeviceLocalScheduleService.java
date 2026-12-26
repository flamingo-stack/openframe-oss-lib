package com.openframe.client.service.rmm;

import com.openframe.client.service.auth.AgentAudit;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.TelemetryStatus;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceLocalTimeDispatchStatus;
import com.openframe.data.document.rmm.schedule.ScheduleDeviceSelectionMode;
import com.openframe.data.document.rmm.schedule.ScheduleLocalMachineTimeDispatch;
import com.openframe.data.document.rmm.schedule.ScheduleScriptTrigger;
import com.openframe.data.document.rmm.schedule.ScheduleTimeReference;
import com.openframe.data.document.rmm.schedule.SoftwareSchedule;
import com.openframe.data.document.rmm.script.ScriptStatus;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.ScheduleDeviceLocalDispatchRepository;
import com.openframe.data.repository.rmm.SoftwareScheduleRepository;
import com.openframe.data.service.rmm.SoftwareScheduleTargetResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.apache.commons.lang3.StringUtils.isBlank;

/** Runs software schedules at the target devices' local time. */
@Service
@ConditionalOnProperty(name = "openframe.rmm.software.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class SoftwareDeviceLocalScheduleService {

    private final SoftwareScheduleRepository scheduleRepository;
    private final SoftwareScheduleTargetResolver targetResolver;
    private final MachineRepository machineRepository;
    private final ScheduleDeviceLocalDispatchRepository dispatchRepository;
    private final SoftwareScheduleFireDispatcher fireDispatcher;
    private final AgentAudit agentAudit;

    @Value("${openframe.rmm.schedule.device-local.catchup-seconds}")
    private long catchupSeconds;

    public void runDueDeviceLocalSchedules(Instant now) {
        List<SoftwareSchedule> schedules = scheduleRepository.findByStatusAndTriggerAndTimeReference(
                ScriptStatus.ACTIVE, ScheduleScriptTrigger.DATE_TIME, ScheduleTimeReference.DEVICE_LOCAL);
        if (schedules.isEmpty()) {
            log.debug("No active device-local software schedules");
            return;
        }
        log.debug("Evaluating {} device-local software schedule(s)", schedules.size());
        schedules.forEach(schedule -> evaluate(schedule, now));
    }

    private void evaluate(SoftwareSchedule schedule, Instant now) {
        try {
            evaluateSchedule(schedule, now);
        } catch (Exception e) {
            log.error("Device-local software schedule evaluation failed scheduleId={} tenantId={}",
                    schedule.getId(), schedule.getTenantId(), e);
        }
    }

    private void evaluateSchedule(SoftwareSchedule schedule, Instant now) {
        Instant startAt = schedule.getStartAt();
        if (startAt == null) {
            log.warn("DEVICE_LOCAL software schedule scheduleId={} has no startAt — skipping", schedule.getId());
            return;
        }
        List<String> targets = resolveTargets(schedule);
        if (targets.isEmpty()) {
            return;
        }

        Map<String, ScheduleLocalMachineTimeDispatch> sentinelByMachine = dispatchRepository
                .findByScheduleIdAndMachineIdIn(schedule.getId(), targets).stream()
                .collect(Collectors.toMap(ScheduleLocalMachineTimeDispatch::getMachineId, Function.identity(), (a, b) -> a));
        Map<String, Machine> machinesById = machineRepository
                .findOnPrimaryByTenantIdAndMachineIdIn(schedule.getTenantId(), new HashSet<>(targets)).stream()
                .collect(Collectors.toMap(Machine::getMachineId, Function.identity(), (a, b) -> a));

        Set<String> currentTargets = schedule.getSelectionMode() == ScheduleDeviceSelectionMode.CRITERIA
                ? Set.copyOf(targets) : Set.copyOf(resolveTargets(schedule));
        LocalDateTime startWallClock = LocalDateTime.ofInstant(startAt, ZoneOffset.UTC);
        targets.stream().filter(currentTargets::contains).map(machinesById::get)
                .filter(DeviceDispatchEligibility::isManaged)
                .forEach(machine -> evaluateDevice(schedule, machine, startWallClock, now,
                        sentinelByMachine.get(machine.getMachineId())));
    }

    private void evaluateDevice(SoftwareSchedule schedule, Machine machine, LocalDateTime startWallClock,
                                Instant now, ScheduleLocalMachineTimeDispatch sentinel) {
        if (machine.getTelemetryStatus() == TelemetryStatus.ONLINE) {
            evaluateOnline(schedule, machine, startWallClock, schedule.getRepeat(), now, sentinel, catchupSeconds);
        } else {
            evaluateOffline(schedule, machine, startWallClock, schedule.getRepeat(), now, sentinel, catchupSeconds);
        }
    }

    private void evaluateOnline(SoftwareSchedule schedule, Machine machine, LocalDateTime startWallClock, Long repeat,
                                Instant now, ScheduleLocalMachineTimeDispatch sentinel, long window) {
        String machineId = machine.getMachineId();
        if (repeat == null && DeviceLocalOccurrence.isHandled(sentinel)) {
            return;
        }

        String zoneId = machine.getTimezone();
        if (isBlank(zoneId)) {
            log.info("DEVICE_LOCAL software scheduleId={} machineId={} has no reported timezone yet — skipping this tick", schedule.getId(), machineId);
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
            log.warn("DEVICE_LOCAL software scheduleId={} machineId={} occurrence fireAt={} past fire window ({}s) — MISSED",
                    schedule.getId(), machineId, fireAt, window);
            return;
        }
        if (!record(schedule, machineId, occurrenceAt, now, ScheduleDeviceLocalTimeDispatchStatus.FIRED, sentinel)) {
            return;
        }
        fireDispatcher.dispatch(schedule, occurrenceAt, List.of(machineId));
        log.info("Dispatched DEVICE_LOCAL software scheduleId={} machineId={} zone={} fireAt={}",
                schedule.getId(), machineId, zone, fireAt);
    }

    private void evaluateOffline(SoftwareSchedule schedule, Machine machine, LocalDateTime startWallClock, Long repeat,
                                 Instant now, ScheduleLocalMachineTimeDispatch sentinel, long window) {
        if (repeat == null && DeviceLocalOccurrence.isHandled(sentinel)) {
            return;
        }
        String machineId = machine.getMachineId();
        String zoneId = machine.getTimezone();

        // Offline: SKIP semantics — mark MISSED once the occurrence is definitely past for the device.
        Instant occurrenceAt;
        Instant latestFireAt;
        if (isBlank(zoneId)) {
            if (repeat != null) {
                return; // recurring + unknown zone: wait until the device reports a zone
            }
            occurrenceAt = startWallClock.toInstant(ZoneOffset.UTC);
            latestFireAt = DeviceLocalOccurrence.latestPossibleFireAt(startWallClock, null);
        } else {
            ZoneId zone = parseZone(schedule, machineId, zoneId);
            if (zone == null) {
                return;
            }
            LocalDateTime occurrence = DeviceLocalOccurrence.currentDueOccurrence(startWallClock, repeat, zone, now);
            if (occurrence == null) {
                return;
            }
            occurrenceAt = occurrence.toInstant(ZoneOffset.UTC);
            latestFireAt = occurrence.atZone(zone).toInstant();
        }
        if (DeviceLocalOccurrence.isAlreadyHandled(sentinel, occurrenceAt)) {
            return;
        }
        if (now.isAfter(latestFireAt.plusSeconds(window))) {
            if (record(schedule, machineId, occurrenceAt, now, ScheduleDeviceLocalTimeDispatchStatus.MISSED, sentinel)) {
                agentAudit.recordScheduleMissed(schedule, List.of(machineId));
            }
            log.warn("DEVICE_LOCAL software scheduleId={} machineId={} offline past fire window — MISSED",
                    schedule.getId(), machineId);
        }
    }

    private List<String> resolveTargets(SoftwareSchedule schedule) {
        return targetResolver.resolveMachineIds(schedule);
    }

    private ZoneId parseZone(SoftwareSchedule schedule, String machineId, String zoneId) {
        ZoneId zone = DeviceLocalOccurrence.parseZone(zoneId);
        if (zone == null) {
            log.warn("DEVICE_LOCAL software scheduleId={} machineId={} has invalid stored timezone '{}' — skipping",
                    schedule.getId(), machineId, zoneId);
        }
        return zone;
    }

    private boolean record(SoftwareSchedule schedule, String machineId, Instant occurrenceAt, Instant now,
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
            log.debug("DEVICE_LOCAL software sentinel written concurrently scheduleId={} machineId={} — skipping",
                    schedule.getId(), machineId);
            return false;
        }
    }
}
