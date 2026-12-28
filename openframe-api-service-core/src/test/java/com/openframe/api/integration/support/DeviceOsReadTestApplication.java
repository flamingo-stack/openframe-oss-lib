package com.openframe.api.integration.support;

import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DateScalarConfig;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.config.JsonScalarConfig;
import com.openframe.api.config.LongScalarConfig;
import com.openframe.api.datafetcher.DeviceDataFetcher;
import com.openframe.api.dataloader.MachineDataLoader;
import com.openframe.api.exception.GraphQLExceptionHandler;
import com.openframe.api.mapper.DeviceFilterOptionMapper;
import com.openframe.api.mapper.GraphQLDeviceMapper;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.mdm.WindowsProfileTicketRuleValidator;
import com.openframe.api.service.FleetVulnerabilityStatusService;
import com.openframe.api.service.NotificationRecipientResolver;
import com.openframe.api.service.TagService;
import com.openframe.api.service.device.DeviceFilterService;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.device.MachinePackageManagerService;
import com.openframe.api.service.processor.DeviceStatusProcessor;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.audit.AuditRecorder;
import com.openframe.data.config.ClientVersionThreshold;
import com.openframe.data.config.TenantIsolationAutoConfiguration;
import com.openframe.data.nats.delivery.route.DeliveryRouter;
import com.openframe.data.nats.delivery.route.NatsAudit;
import com.openframe.data.repository.device.CustomMachineRepositoryImpl;
import com.openframe.data.repository.tag.TagAssignmentRepository;
import com.openframe.data.repository.tag.TagRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.ToolOsSupportService;
import com.openframe.data.service.machine.MachineWriter;
import com.openframe.data.repository.device.mdm.FleetHostDeletionRepository;
import com.openframe.data.service.mdm.FleetHostDeletionRequests;
import com.openframe.data.service.rmm.DeletedMachineCleanup;
import com.openframe.data.service.rmm.ScheduleMutationTransaction;
import com.openframe.data.service.rmm.software.DeviceSoftwareConnectivitySync;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import com.openframe.data.service.rmm.software.SoftwareProjectionTrigger;
import com.openframe.delivery.dispatch.DeliveryDispatcher;
import com.openframe.delivery.dispatch.DeliveryRefresher;
import com.openframe.delivery.track.DeliveryTracker;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.graphql.relay.RelayAutoConfiguration;
import com.openframe.publishing.transaction.MongoTransactionRunner;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.mockito.Mockito;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoRepositoriesAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.test.context.DynamicPropertyRegistrar;

@SpringBootConfiguration
@ImportAutoConfiguration({
        GraphQlAutoConfiguration.class,
        DgsSpringGraphQLAutoConfiguration.class,
        RelayAutoConfiguration.class,
        ValidationAutoConfiguration.class,
        MongoAutoConfiguration.class,
        DataMongoAutoConfiguration.class,
        DataMongoRepositoriesAutoConfiguration.class,
        JacksonAutoConfiguration.class
})
@EnableMongoRepositories(
        basePackages = "com.openframe.data.repository",
        includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = {
                ".*\\.MachineRepository",
                ".*\\.OrganizationRepository",
                ".*\\.ScriptScheduleMachineAssignedRepository",
                ".*\\.ScriptScheduleRepository",
                ".*\\.SoftwareScheduleMachineAssignedRepository",
                ".*\\.SoftwareScheduleRepository",
                ".*\\.SoftwareScheduleOnlineDispatchRepository",
                ".*\\.DeviceOnlineDispatchRepository",
                ".*\\.DeviceSoftwareRepository",
                ".*\\.MdmDeviceEventRepository",
                ".*\\.WindowsProfileDeviceStatusRepository",
                ".*\\.ToolConnectionRepository",
                ".*\\.OrganizationRepository",
                ".*\\.osupdate\\..*"
        }))
@ComponentScan(
        basePackages = {"com.openframe.api", "com.openframe.data"},
        useDefaultFilters = false,
        includeFilters = @ComponentScan.Filter(type = FilterType.CUSTOM, classes = OsUpdateComponentFilter.class))
@Import({
        DeviceDataFetcher.class,
        WindowsMdmProfilesFlag.class,
        MachineDataLoader.class,
        DeviceService.class,
        CursorPageAssembler.class,
        GraphQLExceptionHandler.class,
        InstantScalarConfig.class,
        DateScalarConfig.class,
        LongScalarConfig.class,
        JsonScalarConfig.class,
        ClientVersionThreshold.class,
        CustomMachineRepositoryImpl.class,
        MachineWriter.class,
        DeletedMachineCleanup.class,
        FleetHostDeletionRequests.class,
        FleetHostDeletionRepository.class,
        TenantIsolationAutoConfiguration.class
})
public class DeviceOsReadTestApplication {

    public static final String TENANT_ID = "tenant-a";

    @Bean
    TenantIdProvider tenantIdProvider() {
        return () -> TENANT_ID;
    }

    // The container is no replica set, so no transactions: the mutation runs as is
    @Bean
    ScheduleMutationTransaction scheduleMutationTransaction() throws Throwable {
        ScheduleMutationTransaction scheduleMutationTransaction = Mockito.mock(ScheduleMutationTransaction.class);
        Mockito.when(scheduleMutationTransaction.run(Mockito.any())).thenAnswer(invocation ->
                invocation.<MongoTransactionRunner.Transaction<Object>>getArgument(0).execute());
        return scheduleMutationTransaction;
    }

    @Bean
    WindowsProfileTicketRuleValidator windowsProfileTicketRuleValidator() {
        return Mockito.mock(WindowsProfileTicketRuleValidator.class);
    }

    @Bean
    MachinePackageManagerService machinePackageManagerService() {
        return Mockito.mock(MachinePackageManagerService.class);
    }

    @Bean
    ApiAudit apiAudit() {
        return Mockito.mock(ApiAudit.class);
    }

    @Bean
    AuditRecorder auditRecorder() {
        return Mockito.mock(AuditRecorder.class);
    }

    // The mock still has the @Value field of AuditRecorder, and the key has no default
    @Bean
    DynamicPropertyRegistrar auditFlag() {
        return registry -> registry.add("openframe.audit.enabled", () -> "false");
    }

    @Bean
    DeviceStatusProcessor deviceStatusProcessor() {
        return machine -> { /* no-op for tests */ };
    }

    @Bean
    SoftwareProjectionTrigger softwareProjectionTrigger() {
        return Mockito.mock(SoftwareProjectionTrigger.class);
    }

    @Bean
    DeviceSoftwareConnectivitySync deviceSoftwareConnectivitySync() {
        return Mockito.mock(DeviceSoftwareConnectivitySync.class);
    }

    @Bean
    TagRepository tagRepository() {
        return Mockito.mock(TagRepository.class);
    }

    @Bean
    TagAssignmentRepository tagAssignmentRepository() {
        return Mockito.mock(TagAssignmentRepository.class);
    }

    @Bean
    DeviceFilterOptionMapper deviceFilterOptionMapper() {
        return Mockito.mock(DeviceFilterOptionMapper.class);
    }

    @Bean
    DeviceFilterService deviceFilterService() {
        return Mockito.mock(DeviceFilterService.class);
    }

    @Bean
    TagService tagService() {
        return Mockito.mock(TagService.class);
    }

    @Bean
    FleetVulnerabilityStatusService fleetVulnerabilityStatusService() {
        return Mockito.mock(FleetVulnerabilityStatusService.class);
    }

    @Bean
    GraphQLDeviceMapper graphQLDeviceMapper() {
        return Mockito.mock(GraphQLDeviceMapper.class);
    }

    @Bean
    PackageManagerAvailability packageManagerAvailability() {
        return Mockito.mock(PackageManagerAvailability.class);
    }

    @Bean
    ToolOsSupportService toolOsSupportService() {
        return Mockito.mock(ToolOsSupportService.class);
    }

    @Bean
    NotificationRecipientResolver notificationRecipientResolver() {
        return Mockito.mock(NotificationRecipientResolver.class);
    }

    @Bean
    MeterRegistry meterRegistry() {
        return new SimpleMeterRegistry();
    }

    // The restart prompt service of the policy assigner sends nothing in these tests: no device has a prompt
    @Bean
    DeliveryRouter deliveryRouter() {
        return Mockito.mock(DeliveryRouter.class);
    }

    @Bean
    DeliveryDispatcher deliveryDispatcher() {
        return Mockito.mock(DeliveryDispatcher.class);
    }

    @Bean
    DeliveryTracker deliveryTracker() {
        return Mockito.mock(DeliveryTracker.class);
    }

    @Bean
    NatsAudit natsAudit() {
        return Mockito.mock(NatsAudit.class);
    }

    @Bean
    DeliveryRefresher deliveryRefresher() {
        return Mockito.mock(DeliveryRefresher.class);
    }
}
