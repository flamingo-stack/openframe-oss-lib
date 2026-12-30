package com.openframe.api.datafetcher.rmm;

import com.openframe.api.dataloader.DeviceOsProductTypeDataLoader;
import com.openframe.api.dataloader.DeviceOsUpdatePolicyDataLoader;
import com.openframe.api.dataloader.OsUpdateDeviceCountsDataLoader;
import com.openframe.api.dataloader.OsUpdateOsProductNamesDataLoader;
import com.openframe.api.mapper.DeviceOsGraphQLMapper;
import com.openframe.api.mapper.DeviceOsResponseMapper;
import com.openframe.api.mapper.GraphQLDeviceMapper;
import com.openframe.api.mapper.OsUpdateGraphQLMapper;
import com.openframe.api.mapper.OsUpdateResponseMapper;
import com.openframe.api.mapper.OsVersionResponseMapper;
import com.openframe.api.service.mdm.WindowsProfileTicketRuleValidator;
import com.openframe.api.service.rmm.osupdate.OsVersionService;
import com.openframe.api.service.rmm.osupdate.release.WindowsEditionGroupResolver;
import com.openframe.api.service.rmm.osupdate.release.WindowsReleaseMatcher;
import com.openframe.data.repository.rmm.osupdate.OsVersionBuildRepository;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.api.service.rmm.osupdate.DeviceOsPendingUpdateService;
import com.openframe.api.service.rmm.osupdate.DeviceOsStateService;
import com.openframe.api.service.rmm.osupdate.DeviceOsUpdateHistoryService;
import com.openframe.api.service.rmm.osupdate.OsUpdateDeliveryRefresher;
import com.openframe.api.service.rmm.osupdate.OsUpdateOnDeviceService;
import com.openframe.api.service.rmm.osupdate.OsUpdateService;
import com.openframe.data.nats.osupdate.OsUpdatePolicyStateService;
import com.openframe.data.nats.osupdate.OsUpdateRestartPromptService;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsPendingUpdateRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsUpdateHistoryRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.api.mapper.OsUpdatePolicyResponseMapper;
import com.openframe.api.mapper.OsUpdatePolicyTurnOnResponseMapper;
import com.openframe.api.mapper.OsUpdateSettingsResponseMapper;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyService;
import com.openframe.api.service.rmm.osupdate.OsUpdateDefaultPolicyFactory;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyTurnOnPlanner;
import com.openframe.api.service.rmm.osupdate.OsUpdateSettingsService;
import com.openframe.data.service.rmm.osupdate.OsUpdatePolicyChooser;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyDeviceAssigner;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyDeviceChecker;
import com.openframe.api.service.rmm.osupdate.OsUpdatePolicyValidator;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateSettingsRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DeviceOsWiringTest {

    private static final String FLAG = "openframe.rmm.os-update.enabled";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context ->
                    context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(MachineRepository.class, () -> mock(MachineRepository.class))
            .withBean(DeviceOsStateRepository.class, () -> mock(DeviceOsStateRepository.class))
            .withBean(DeviceOsPendingUpdateRepository.class, () -> mock(DeviceOsPendingUpdateRepository.class))
            .withBean(OsUpdateRepository.class, () -> mock(OsUpdateRepository.class))
            .withBean(OsVersionBuildRepository.class, () -> mock(OsVersionBuildRepository.class))
            .withBean(DeviceOsUpdateHistoryRepository.class, () -> mock(DeviceOsUpdateHistoryRepository.class))
            .withBean(OsUpdateOnDeviceRepository.class, () -> mock(OsUpdateOnDeviceRepository.class))
            .withBean(DeviceService.class, () -> mock(DeviceService.class))
            .withBean(TenantIdProvider.class, () -> mock(TenantIdProvider.class))
            .withBean(OsUpdatePolicyRepository.class, () -> mock(OsUpdatePolicyRepository.class))
            .withBean(OsUpdateSettingsRepository.class, () -> mock(OsUpdateSettingsRepository.class))
            .withBean(GraphQLDeviceMapper.class, () -> mock(GraphQLDeviceMapper.class))
            .withBean(OsUpdateRestartPromptService.class, () -> mock(OsUpdateRestartPromptService.class))
            .withBean(OsUpdatePolicyStateService.class, () -> mock(OsUpdatePolicyStateService.class))
            .withBean(OsUpdateDeliveryRefresher.class, () -> mock(OsUpdateDeliveryRefresher.class))
            .withBean(WindowsProfileTicketRuleValidator.class, () -> mock(WindowsProfileTicketRuleValidator.class))
            .withBean(OrganizationRepository.class, () -> mock(OrganizationRepository.class))
            .withUserConfiguration(DeviceOsDataFetcher.class, DeviceOsStateService.class,
                    DeviceOsPendingUpdateService.class, DeviceOsUpdateHistoryService.class, CursorPageAssembler.class,
                    DeviceOsResponseMapper.class, DeviceOsGraphQLMapper.class,
                    OsUpdateDataFetcher.class, OsUpdateService.class, OsUpdateOnDeviceService.class, OsUpdateResponseMapper.class,
                    OsUpdateGraphQLMapper.class, OsUpdateDeviceCountsDataLoader.class,
                    OsUpdateOsProductNamesDataLoader.class,
                    DeviceOsProductTypeDataLoader.class, DeviceOsUpdatePolicyDataLoader.class,
                    OsUpdatePolicyDataFetcher.class, OsUpdatePolicyService.class,
                    OsUpdatePolicyValidator.class, OsUpdatePolicyDeviceChecker.class, OsUpdatePolicyResponseMapper.class,
                    OsUpdateSettingsDataFetcher.class, OsUpdateSettingsService.class,
                    OsUpdateSettingsResponseMapper.class,
                    OsUpdatePolicyTurnOnPlanner.class, OsUpdateDefaultPolicyFactory.class,
                    OsUpdatePolicyTurnOnResponseMapper.class,
                    OsUpdatePolicyChooser.class, OsUpdatePolicyDeviceAssigner.class,
                    OsVersionService.class, OsVersionResponseMapper.class, WindowsReleaseMatcher.class,
                    WindowsEditionGroupResolver.class);

    @Test
    void osUpdateFlagAbsent_nothingOfTheReadSideRuns() {
        runner.run(context -> assertThat(context)
                .hasNotFailed()
                .doesNotHaveBean(DeviceOsDataFetcher.class)
                .doesNotHaveBean(DeviceOsStateService.class)
                .doesNotHaveBean(DeviceOsPendingUpdateService.class)
                .doesNotHaveBean(DeviceOsUpdateHistoryService.class)
                .doesNotHaveBean(DeviceOsResponseMapper.class)
                .doesNotHaveBean(DeviceOsGraphQLMapper.class)
                .doesNotHaveBean(OsUpdateDataFetcher.class)
                .doesNotHaveBean(OsUpdateService.class)
                .doesNotHaveBean(OsUpdateOnDeviceService.class)
                .doesNotHaveBean(OsUpdateResponseMapper.class)
                .doesNotHaveBean(OsUpdateGraphQLMapper.class)
                .doesNotHaveBean(OsUpdateDeviceCountsDataLoader.class)
                .doesNotHaveBean(OsUpdateOsProductNamesDataLoader.class)
                .doesNotHaveBean(DeviceOsProductTypeDataLoader.class)
                .doesNotHaveBean(DeviceOsUpdatePolicyDataLoader.class)
                .doesNotHaveBean(OsUpdatePolicyDataFetcher.class)
                .doesNotHaveBean(OsUpdatePolicyService.class)
                .doesNotHaveBean(OsUpdatePolicyValidator.class)
                .doesNotHaveBean(OsUpdatePolicyDeviceChecker.class)
                .doesNotHaveBean(OsUpdatePolicyDeviceAssigner.class)
                .doesNotHaveBean(OsUpdatePolicyResponseMapper.class)
                .doesNotHaveBean(OsUpdateSettingsDataFetcher.class)
                .doesNotHaveBean(OsUpdateSettingsService.class)
                .doesNotHaveBean(OsUpdateSettingsResponseMapper.class)
                .doesNotHaveBean(OsUpdatePolicyTurnOnPlanner.class)
                .doesNotHaveBean(OsUpdateDefaultPolicyFactory.class)
                .doesNotHaveBean(OsUpdatePolicyTurnOnResponseMapper.class)
                .doesNotHaveBean(OsVersionService.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "yes"})
    void osUpdateFlagAnythingButTrue_nothingOfTheReadSideRuns(String value) {
        runner.withPropertyValues(FLAG + "=" + value).run(context -> assertThat(context)
                .hasNotFailed()
                .doesNotHaveBean(DeviceOsDataFetcher.class)
                .doesNotHaveBean(DeviceOsStateService.class)
                .doesNotHaveBean(DeviceOsPendingUpdateService.class)
                .doesNotHaveBean(DeviceOsUpdateHistoryService.class)
                .doesNotHaveBean(DeviceOsResponseMapper.class)
                .doesNotHaveBean(DeviceOsGraphQLMapper.class)
                .doesNotHaveBean(OsUpdateDataFetcher.class)
                .doesNotHaveBean(OsUpdateService.class)
                .doesNotHaveBean(OsUpdateOnDeviceService.class)
                .doesNotHaveBean(OsUpdateResponseMapper.class)
                .doesNotHaveBean(OsUpdateGraphQLMapper.class)
                .doesNotHaveBean(OsUpdateDeviceCountsDataLoader.class)
                .doesNotHaveBean(OsUpdateOsProductNamesDataLoader.class)
                .doesNotHaveBean(DeviceOsProductTypeDataLoader.class)
                .doesNotHaveBean(DeviceOsUpdatePolicyDataLoader.class)
                .doesNotHaveBean(OsUpdatePolicyDataFetcher.class)
                .doesNotHaveBean(OsUpdatePolicyService.class)
                .doesNotHaveBean(OsUpdatePolicyValidator.class)
                .doesNotHaveBean(OsUpdatePolicyDeviceChecker.class)
                .doesNotHaveBean(OsUpdatePolicyDeviceAssigner.class)
                .doesNotHaveBean(OsUpdatePolicyResponseMapper.class)
                .doesNotHaveBean(OsUpdateSettingsDataFetcher.class)
                .doesNotHaveBean(OsUpdateSettingsService.class)
                .doesNotHaveBean(OsUpdateSettingsResponseMapper.class)
                .doesNotHaveBean(OsUpdatePolicyTurnOnPlanner.class)
                .doesNotHaveBean(OsUpdateDefaultPolicyFactory.class)
                .doesNotHaveBean(OsUpdatePolicyTurnOnResponseMapper.class)
                .doesNotHaveBean(OsVersionService.class));
    }

    @Test
    void osUpdateFlagOn_wholeReadSideRuns() {
        runner.withPropertyValues(FLAG + "=true").run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(DeviceOsDataFetcher.class)
                .hasSingleBean(DeviceOsStateService.class)
                .hasSingleBean(DeviceOsPendingUpdateService.class)
                .hasSingleBean(DeviceOsUpdateHistoryService.class)
                .hasSingleBean(CursorPageAssembler.class)
                .hasSingleBean(DeviceOsResponseMapper.class)
                .hasSingleBean(DeviceOsGraphQLMapper.class)
                .hasSingleBean(OsUpdateDataFetcher.class)
                .hasSingleBean(OsUpdateService.class)
                .hasSingleBean(OsUpdateOnDeviceService.class)
                .hasSingleBean(OsUpdateResponseMapper.class)
                .hasSingleBean(OsUpdateGraphQLMapper.class)
                .hasSingleBean(OsUpdateDeviceCountsDataLoader.class)
                .hasSingleBean(OsUpdateOsProductNamesDataLoader.class)
                .hasSingleBean(DeviceOsProductTypeDataLoader.class)
                .hasSingleBean(DeviceOsUpdatePolicyDataLoader.class)
                .hasSingleBean(OsUpdatePolicyDataFetcher.class)
                .hasSingleBean(OsUpdatePolicyService.class)
                .hasSingleBean(OsUpdatePolicyValidator.class)
                .hasSingleBean(OsUpdatePolicyDeviceChecker.class)
                .hasSingleBean(OsUpdatePolicyDeviceAssigner.class)
                .hasSingleBean(OsUpdatePolicyResponseMapper.class)
                .hasSingleBean(OsUpdateSettingsDataFetcher.class)
                .hasSingleBean(OsUpdateSettingsService.class)
                .hasSingleBean(OsUpdateSettingsResponseMapper.class)
                .hasSingleBean(OsUpdatePolicyTurnOnPlanner.class)
                .hasSingleBean(OsUpdateDefaultPolicyFactory.class)
                .hasSingleBean(OsUpdatePolicyTurnOnResponseMapper.class)
                .hasSingleBean(OsVersionService.class));
    }

    @Test
    void osUpdateFlagOn_servicesNamedApartFromTheClientCoreServicesOfTheSameClassName() {
        runner.withPropertyValues(FLAG + "=true").run(context -> assertThat(context)
                .hasNotFailed()
                .hasBean("apiDeviceOsStateService")
                .hasBean("apiDeviceOsPendingUpdateService")
                .hasBean("apiDeviceOsUpdateHistoryService")
                .hasBean("apiOsUpdateService")
                .hasBean("apiOsUpdateOnDeviceService")
                .hasBean("apiCursorPageAssembler"));
    }
}
