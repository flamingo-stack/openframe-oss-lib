package com.openframe.api.service.rmm.fleet;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.openframe.data.document.device.Machine;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.sdk.fleetmdm.model.FleetSoftware;
import com.openframe.sdk.fleetmdm.model.Host;
import com.openframe.sdk.fleetmdm.model.HostSearchRequest;
import com.openframe.security.access.CallerCustomers;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.springframework.util.CollectionUtils.isEmpty;

/**
 * The Fleet hosts with their software and the device each one is, kept per tenant for a short while. The snapshot is
 * loaded across every customer, whoever asks first, and narrowed to the caller's customers on every read, so one
 * caller's view never reaches another (design doc #55, section 5).
 */
@Component
@ConditionalOnProperty(name = "openframe.rmm.software.enabled", havingValue = "true")
@RequiredArgsConstructor
public class CorrelatedHostSoftwareCache {

    private static final int HOSTS_PAGE = 100;
    private static final Duration TTL = Duration.ofMinutes(2);

    private final FleetHostMachineResolver hostMachineResolver;
    private final TenantIdProvider tenantIdProvider;
    private final Cache<String, Snapshot> byTenant = Caffeine.newBuilder()
            .expireAfterWrite(TTL)
            .build();

    public record Snapshot(Map<Long, Machine> machinesByHostId,
                           Map<Long, List<FleetSoftware>> softwareByHostId) {
    }

    /** The hosts and devices the caller may see: every one for a caller with every customer. */
    public Snapshot snapshot(Function<HostSearchRequest, List<Host>> hostSearch) {
        String tenantId = tenantIdProvider.getTenantId();
        Snapshot everyCustomer = byTenant.get(tenantId,
                key -> CallerCustomers.asSystem(() -> load(key, hostSearch)));
        Optional<Set<String>> scope = CallerCustomers.restriction();
        return scope.map(customers -> withinCustomers(everyCustomer, customers)).orElse(everyCustomer);
    }

    /** The hosts whose device belongs to one of {@code customers}, as the device's customer filter would keep them. */
    private static Snapshot withinCustomers(Snapshot snapshot, Set<String> customers) {
        Map<Long, Machine> machines = new LinkedHashMap<>();
        snapshot.machinesByHostId().forEach((hostId, machine) -> {
            if (machine.getOrganizationId() != null && customers.contains(machine.getOrganizationId())) {
                machines.put(hostId, machine);
            }
        });
        Map<Long, List<FleetSoftware>> software = new LinkedHashMap<>();
        snapshot.softwareByHostId().forEach((hostId, installed) -> {
            if (machines.containsKey(hostId)) {
                software.put(hostId, installed);
            }
        });
        return new Snapshot(machines, software);
    }

    public Map<Long, List<FleetSoftware>> softwareByHostId(Function<HostSearchRequest, List<Host>> hostSearch) {
        return snapshot(hostSearch).softwareByHostId();
    }

    private Snapshot load(String tenantId, Function<HostSearchRequest, List<Host>> hostSearch) {
        List<Host> hosts = fetchHostsWithSoftware(hostSearch);
        Map<Long, Machine> correlated = hostMachineResolver.resolve(tenantId, hosts);
        Map<Long, List<FleetSoftware>> software = hosts.stream()
                .filter(host -> correlated.containsKey(host.getId()))
                .collect(Collectors.toMap(Host::getId, CorrelatedHostSoftwareCache::softwareOf));
        return new Snapshot(correlated, software);
    }

    private static List<Host> fetchHostsWithSoftware(Function<HostSearchRequest, List<Host>> hostSearch) {
        Map<Long, Host> byId = new LinkedHashMap<>();
        int page = 0;
        List<Host> batch;
        do {
            HostSearchRequest request = hostsWithSoftwarePage(page);
            batch = hostSearch.apply(request);
            batch.stream()
                    .filter(CorrelatedHostSoftwareCache::hasId)
                    .forEach(host -> addOnce(byId, host));
            page++;
        } while (isFullPage(batch));
        return new ArrayList<>(byId.values());
    }

    private static HostSearchRequest hostsWithSoftwarePage(int page) {
        HostSearchRequest request = new HostSearchRequest();
        request.setPage(page);
        request.setPerPage(HOSTS_PAGE);
        request.includeSoftware();
        return request;
    }

    private static boolean hasId(Host host) {
        return host.getId() != null;
    }

    private static void addOnce(Map<Long, Host> byId, Host host) {
        Long hostId = host.getId();
        byId.putIfAbsent(hostId, host);
    }

    private static boolean isFullPage(List<Host> batch) {
        return batch.size() == HOSTS_PAGE;
    }

    private static List<FleetSoftware> softwareOf(Host host) {
        List<FleetSoftware> software = host.getSoftware();
        return isEmpty(software) ? List.of() : software;
    }
}
