package com.openframe.data.nats.delivery.route;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.service.machine.AgentVersionService;
import com.openframe.delivery.dispatch.DeliveryHandOffFailedException;
import com.openframe.delivery.metrics.DeliveryMetrics;
import com.openframe.delivery.spec.DeliveryAudience;
import com.openframe.delivery.spec.DeliverySeed;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static java.util.stream.Collectors.toSet;

// the one place a command leaves for the agent: the route is picked by the version the machine's client runs.
// ObjectProvider: a service with no route on its classpath still boots, its commands then reach no one. Two routes
// of one generation on one type would make the pick an accident of bean order: the start fails instead
@Slf4j
@Component
public class DeliveryRouter {

    private static final Comparator<DeliveryRoute> NEWEST_FIRST = Comparator.comparingInt(DeliveryRoute::getGeneration).reversed();

    private final Map<DeliveryType, List<DeliveryRoute>> routesByType = new EnumMap<>(DeliveryType.class);
    private final AgentVersionService agentVersions;
    private final DeliveryMetrics metrics;

    public DeliveryRouter(ObjectProvider<DeliveryRoute> routes, AgentVersionService agentVersions, DeliveryMetrics metrics) {
        this.agentVersions = agentVersions;
        this.metrics = metrics;
        routes.orderedStream().sorted(NEWEST_FIRST).forEach(this::register);
        log.info("Delivery routes by type: {}", describeRoutes());
    }

    // true when a route carried the command. False is a machine the type cannot reach, not a failure: an agent
    // below the engine's floor on a type without a legacy subject (every type but the script batch), or a type
    // switched off everywhere. Counted, not alerted: it is the expected state of an old agent
    public boolean dispatch(DeliverySeed seed) {
        if (seed.getAudience() == DeliveryAudience.EVERY_MACHINE) {
            return dispatchToEveryMachine(seed);
        }
        DeliveryType type = seed.getType();
        String machineId = seed.getMachineId();
        String agentVersion = agentVersions.find(machineId).orElse("");
        Optional<DeliveryRoute> route = reachingRoute(type, agentVersion);
        route.ifPresent(reaching -> reaching.send(seed));
        if (route.isEmpty()) {
            recordUnreachable(type, machineId, agentVersion);
        }
        return route.isPresent();
    }

    // WARNING: one machine per seed, a seed for every machine is refused. Returns the seeds no route reaches (false
    // of dispatch). A route whose hand-off failed does not stop the other routes; after all of them ran
    // DeliveryHandOffFailedException names every machine whose command did not leave: the failed hand-offs and the
    // seeds no route reaches. No seed: nothing read
    public List<DeliverySeed> dispatchAll(Collection<? extends DeliverySeed> seeds) {
        if (seeds.isEmpty()) {
            return List.of();
        }
        seeds.forEach(DeliveryRouter::requireOneMachine);
        Set<String> machineIds = seeds.stream()
                .map(DeliverySeed::getMachineId)
                .collect(toSet());
        Map<String, String> agentVersionByMachine = agentVersions.findAll(machineIds);
        Map<DeliveryRoute, List<DeliverySeed>> seedsByRoute = new LinkedHashMap<>();
        List<DeliverySeed> unreachable = new ArrayList<>();
        for (DeliverySeed seed : seeds) {
            DeliveryType type = seed.getType();
            String machineId = seed.getMachineId();
            String agentVersion = agentVersionByMachine.getOrDefault(machineId, "");
            Optional<DeliveryRoute> route = reachingRoute(type, agentVersion);
            route.ifPresent(reaching -> addSeed(seedsByRoute, reaching, seed));
            if (route.isEmpty()) {
                recordUnreachable(type, machineId, agentVersion);
                unreachable.add(seed);
            }
        }
        List<DeliveryHandOffFailedException> handOffFailures = sendAll(seedsByRoute);
        if (!handOffFailures.isEmpty()) {
            throw notLeft(handOffFailures, unreachable);
        }
        return unreachable;
    }

    // whether a command dispatched now for a machine that is not online waits for it on its route: a caller that
    // used to hold such commands itself keeps doing so only for the machines whose route does not
    public boolean holdsForOfflineMachine(DeliveryType type, String machineId) {
        String agentVersion = agentVersions.find(machineId).orElse("");
        return reachingRoute(type, agentVersion)
                .map(route -> route.holdsForOfflineMachine(type))
                .orElse(false);
    }

    // the machines among these that a route reaches for the type: the pick dispatch would make, for a caller that
    // splits its targets between the engine and another path before it writes anything
    public Set<String> reachable(DeliveryType type, Collection<String> machineIds) {
        Map<String, String> agentVersionByMachine = agentVersions.findAll(machineIds);
        return machineIds.stream()
                .filter(machineId -> reachingRoute(type, agentVersionByMachine.getOrDefault(machineId, "")).isPresent())
                .collect(toSet());
    }

    public boolean reaches(DeliveryType type, String machineId) {
        String agentVersion = agentVersions.find(machineId).orElse("");
        return reachingRoute(type, agentVersion).isPresent();
    }

    private Optional<DeliveryRoute> reachingRoute(DeliveryType type, String agentVersion) {
        return routesOf(type).stream()
                .filter(candidate -> candidate.canReach(type, agentVersion))
                .findFirst();
    }

    private static void addSeed(Map<DeliveryRoute, List<DeliverySeed>> seedsByRoute, DeliveryRoute route,
                                DeliverySeed seed) {
        List<DeliverySeed> seeds = seedsByRoute.computeIfAbsent(route, ignored -> new ArrayList<>());
        seeds.add(seed);
    }

    private static List<DeliveryHandOffFailedException> sendAll(Map<DeliveryRoute, List<DeliverySeed>> seedsByRoute) {
        List<DeliveryHandOffFailedException> handOffFailures = new ArrayList<>();
        for (Map.Entry<DeliveryRoute, List<DeliverySeed>> seedsOfRoute : seedsByRoute.entrySet()) {
            DeliveryRoute route = seedsOfRoute.getKey();
            List<DeliverySeed> seeds = seedsOfRoute.getValue();
            try {
                route.sendAll(seeds);
            } catch (DeliveryHandOffFailedException handOffFailed) {
                handOffFailures.add(handOffFailed);
            }
        }
        return handOffFailures;
    }

    private static DeliveryHandOffFailedException notLeft(List<DeliveryHandOffFailedException> handOffFailures,
                                                         List<DeliverySeed> unreachable) {
        List<String> machineIds = new ArrayList<>();
        handOffFailures.stream()
                .map(DeliveryHandOffFailedException::getMachineIds)
                .forEach(machineIds::addAll);
        unreachable.stream()
                .map(DeliverySeed::getMachineId)
                .forEach(machineIds::add);
        DeliveryHandOffFailedException firstFailure = handOffFailures.getFirst();
        return new DeliveryHandOffFailedException(machineIds, firstFailure);
    }

    private static void requireOneMachine(DeliverySeed seed) {
        if (seed.getAudience() == DeliveryAudience.EVERY_MACHINE) {
            DeliveryType type = seed.getType();
            throw new IllegalArgumentException("A seed for every machine goes out alone, not among many: " + type);
        }
    }

    private void recordUnreachable(DeliveryType type, String machineId, String agentVersion) {
        metrics.recordUnreachable(type, DeliveryAudience.MACHINE);
        log.info("No delivery route reaches the machine: type={} machineId={} agentVersion={}",
                type, machineId, agentVersion);
    }

    private boolean dispatchToEveryMachine(DeliverySeed seed) {
        DeliveryType type = seed.getType();
        List<DeliveryRoute> routes = routesOf(type).stream()
                .filter(candidate -> candidate.canReachEveryMachine(type))
                .toList();
        routes.forEach(route -> route.sendToEveryMachine(seed));
        if (routes.isEmpty()) {
            metrics.recordUnreachable(type, DeliveryAudience.EVERY_MACHINE);
            log.info("No delivery route carries the type to every machine: type={} targetId={}", type, seed.getTargetId());
        }
        return !routes.isEmpty();
    }

    private List<DeliveryRoute> routesOf(DeliveryType type) {
        return routesByType.getOrDefault(type, List.of());
    }

    private void register(DeliveryRoute route) {
        for (DeliveryType type : route.getTypes()) {
            List<DeliveryRoute> routes = routesByType.computeIfAbsent(type, ignored -> new ArrayList<>());
            requireNewGeneration(routes, route, type);
            routes.add(route);
        }
    }

    private static void requireNewGeneration(List<DeliveryRoute> routes, DeliveryRoute route, DeliveryType type) {
        int generation = route.getGeneration();
        Optional<DeliveryRoute> sameGeneration = routes.stream()
                .filter(registered -> registered.getGeneration() == generation)
                .findFirst();
        sameGeneration.ifPresent(registered -> {
            throw new IllegalStateException("Two delivery routes of generation " + generation + " cover " + type + ": "
                    + registered.getClass().getSimpleName() + " and " + route.getClass().getSimpleName());
        });
    }

    private Map<DeliveryType, List<Integer>> describeRoutes() {
        Map<DeliveryType, List<Integer>> generations = new EnumMap<>(DeliveryType.class);
        routesByType.forEach((type, routes) -> generations.put(type, routes.stream().map(DeliveryRoute::getGeneration).toList()));
        return generations;
    }
}
