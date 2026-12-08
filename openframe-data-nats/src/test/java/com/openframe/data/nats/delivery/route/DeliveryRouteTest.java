package com.openframe.data.nats.delivery.route;

import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.data.nats.delivery.ClientUninstallDeliverySeed;
import com.openframe.delivery.spec.DeliverySeed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeliveryRouteTest {

    private ClientUninstallDeliverySeed seed;
    private ClientUninstallDeliverySeed otherSeed;
    private OneByOneRoute route;

    @BeforeEach
    void setUp() {
        seed = new ClientUninstallDeliverySeed("mach-42");
        otherSeed = new ClientUninstallDeliverySeed("mach-43");
        route = new OneByOneRoute();
    }

    @Test
    void sendAll_routeWithoutAHandOffForMany_eachSeedSentInOrder() {
        // execution
        route.sendAll(List.of(seed, otherSeed));

        // verifications
        assertThat(route.sent).containsExactly(seed, otherSeed);
    }

    @Test
    void sendAll_aSeedFails_theOnesAfterItNotSentAndTheFailurePassedOn() {
        // setup
        IllegalStateException natsDown = new IllegalStateException("nats down");
        route.failure = natsDown;

        // execution + verifications
        assertThatThrownBy(() -> route.sendAll(List.of(seed, otherSeed))).isSameAs(natsDown);
        assertThat(route.sent).containsExactly(seed);
    }

    private static class OneByOneRoute implements DeliveryRoute {

        private final List<DeliverySeed> sent = new ArrayList<>();
        private RuntimeException failure;

        @Override
        public Set<DeliveryType> getTypes() {
            return Set.of(DeliveryType.CLIENT_UNINSTALL);
        }

        @Override
        public int getGeneration() {
            return 0;
        }

        @Override
        public boolean canReach(DeliveryType type, String agentVersion) {
            return true;
        }

        @Override
        public boolean canReachEveryMachine(DeliveryType type) {
            return false;
        }

        @Override
        public boolean holdsForOfflineMachine(DeliveryType type) {
            return false;
        }

        @Override
        public void send(DeliverySeed seed) {
            sent.add(seed);
            if (failure != null) {
                throw failure;
            }
        }

        @Override
        public void sendToEveryMachine(DeliverySeed seed) {
            throw new UnsupportedOperationException();
        }
    }
}
