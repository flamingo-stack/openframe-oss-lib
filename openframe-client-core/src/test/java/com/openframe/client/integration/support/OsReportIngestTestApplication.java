package com.openframe.client.integration.support;

import com.openframe.client.publisher.EventLogsPublisher;
import com.openframe.data.config.MongoIndexConfig;
import com.openframe.client.listener.rmm.MachinePackageManagersListener;
import com.openframe.client.service.NatsTopicMachineIdExtractor;
import com.openframe.client.service.auth.AgentAudit;
import com.openframe.client.service.rmm.BootstrapDispatch;
import com.openframe.client.service.rmm.MachinePackageManagersService;
import com.openframe.client.service.rmm.PackageManagerBootstrapService;
import com.openframe.client.service.rmm.PackageManagerDetailsTracker;
import com.openframe.data.config.ClientVersionThreshold;
import com.openframe.data.config.PackageManagerProperties;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.delivery.route.NatsAudit;
import com.openframe.data.repository.device.CustomMachineRepositoryImpl;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.service.mdm.FleetHostDeletionRequests;
import com.openframe.data.service.rmm.DeletedMachineCleanup;
import com.openframe.data.service.rmm.ScheduleMutationTransaction;
import com.openframe.data.service.rmm.software.SoftwareProjectionTrigger;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.dispatch.DeliveryDispatcher;
import com.openframe.delivery.track.DeliveryTracker;
import com.openframe.notification.NotificationEmitter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.nats.client.Connection;
import io.nats.client.Nats;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoRepositoriesAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.test.context.DynamicPropertyRegistrar;

import java.util.Collection;
import java.util.Map;
import java.util.stream.Stream;

@SpringBootConfiguration
@ImportAutoConfiguration({
        MongoAutoConfiguration.class,
        DataMongoAutoConfiguration.class,
        DataMongoRepositoriesAutoConfiguration.class,
        JacksonAutoConfiguration.class
})
@EnableMongoRepositories(
        basePackages = "com.openframe.data.repository",
        includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = {
                ".*\\.MachineRepository",
                ".*\\.ScriptScheduleMachineAssignedRepository",
                ".*\\.ScriptScheduleRepository",
                ".*\\.DeviceOnlineDispatchRepository",
                ".*\\.SoftwareScheduleMachineAssignedRepository",
                ".*\\.SoftwareScheduleRepository",
                ".*\\.SoftwareScheduleOnlineDispatchRepository",
                ".*\\.DeviceSoftwareRepository",
                ".*\\.MdmDeviceEventRepository",
                ".*\\.WindowsProfileDeviceStatusRepository",
                ".*\\.osupdate\\..*"
        }))
@ComponentScan(
        basePackages = {"com.openframe.client", "com.openframe.data"},
        useDefaultFilters = false,
        includeFilters = @ComponentScan.Filter(type = FilterType.CUSTOM, classes = OsUpdateComponentFilter.class))
@Import({
        MongoIndexConfig.class,
        ClientVersionThreshold.class,
        CustomMachineRepositoryImpl.class,
        MachineWriter.class,
        DeletedMachineCleanup.class,
        ScheduleMutationTransaction.class,
        NatsTopicMachineIdExtractor.class,
        MachinePackageManagersListener.class,
        MachinePackageManagersService.class,
        PackageManagerDetailsTracker.class,
        DeliveryProperties.class
})
public class OsReportIngestTestApplication {

    public static final String TENANT_ID = "tenant-a";

    @Bean(destroyMethod = "close")
    public Connection natsConnection(@Value("${nats.spring.server}") String server) throws Exception {
        return Nats.connect(server);
    }

    @Bean
    public TenantIdProvider tenantIdProvider() {
        return () -> TENANT_ID;
    }

    @Bean
    public PackageManagerProperties packageManagerProperties() {
        return new PackageManagerProperties();
    }

    @Bean
    public PackageManagerBootstrapService packageManagerBootstrapService() {
        PackageManagerBootstrapService bootstrapService = Mockito.mock(PackageManagerBootstrapService.class);
        Mockito.when(bootstrapService.dispatchInstall(Mockito.anyString(), Mockito.any(PackageManagerType.class)))
                .thenReturn(BootstrapDispatch.notRunning());
        return bootstrapService;
    }

    @Bean
    public MeterRegistry meterRegistry() {
        return new SimpleMeterRegistry();
    }

    @Bean
    public NotificationEmitter notificationEmitter() {
        return Mockito.mock(NotificationEmitter.class);
    }

    @Bean
    public EventLogsPublisher eventLogsPublisher() {
        return Mockito.mock(EventLogsPublisher.class);
    }

    @Bean
    public SoftwareProjectionTrigger softwareProjectionTrigger() {
        return Mockito.mock(SoftwareProjectionTrigger.class);
    }

    @Bean
    public FleetHostDeletionRequests fleetHostDeletionRequests() {
        return Mockito.mock(FleetHostDeletionRequests.class);
    }

    @Bean
    public DeliveryRouter deliveryRouter() {
        return Mockito.mock(DeliveryRouter.class);
    }

    @Bean
    public DeliveryDispatcher deliveryDispatcher() {
        return Mockito.mock(DeliveryDispatcher.class);
    }

    @Bean
    public DeliveryTracker deliveryTracker() {
        return Mockito.mock(DeliveryTracker.class);
    }

    @Bean
    public DynamicPropertyRegistrar requiredDeliverySettings() {
        Map<String, Object> settings = Map.of(
                "sweep.interval", 60_000,
                "sweep.batch-size", 100,
                "defaults.ack-threshold-seconds", 60,
                "defaults.max-attempts", 5,
                "defaults.backoff.multiplier", 1.0,
                "defaults.backoff.max-interval-seconds", 60,
                "defaults.backoff.jitter", 0.0,
                "defaults.offline-behavior", "RETRY_ON_RECONNECT",
                "defaults.reconnect-window-seconds", 3_600);
        Map<String, Object> runSettings = Map.of(
                "defaults.result-timeout-seconds", 600,
                "defaults.ttl-seconds", 86_400,
                "defaults.max-runs", 1,
                "defaults.rerun-after-seconds", 60);
        return registry -> Stream.of(settings, runSettings)
                .map(Map::entrySet)
                .flatMap(Collection::stream)
                .forEach(setting -> registry.add("openframe.delivery." + setting.getKey(), setting::getValue));
    }

    @Bean
    public NatsAudit natsAudit() {
        return Mockito.mock(NatsAudit.class);
    }

    @Bean
    public AgentAudit agentAudit() {
        return Mockito.mock(AgentAudit.class);
    }

    @Bean
    public static PropertySourcesPlaceholderConfigurer propertySourcesPlaceholderConfigurer() {
        return new PropertySourcesPlaceholderConfigurer();
    }
}
