package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.DeviceOsReportMetrics;
import com.openframe.client.listener.rmm.MachineOsUpdatesListener;
import com.openframe.client.listener.rmm.OsUpdateInstallResultListener;
import com.openframe.client.listener.rmm.OsUpdateRestartStatusListener;
import com.openframe.client.metrics.OsUpdateInstallMetrics;
import com.openframe.client.scheduler.OsUpdateInstallScheduler;
import com.openframe.client.scheduler.OsUpdatePolicyInstallScheduler;
import com.openframe.client.service.NatsTopicMachineIdExtractor;
import com.openframe.client.service.auth.AgentAudit;
import com.openframe.client.service.rmm.osupdate.parser.DeviceOsReportParser;
import com.openframe.data.nats.osupdate.OsUpdateInstallDispatchService;
import com.openframe.data.nats.osupdate.OsUpdatePolicyStateService;
import com.openframe.data.nats.osupdate.OsUpdateRestartPromptService;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.osupdate.DeviceOsStateRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdatePolicyRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.track.DeliveryTracker;
import com.openframe.notification.NotificationEmitter;
import io.nats.client.Connection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DeviceOsWiringTest {

    private static final String FLAG = "openframe.rmm.os-update.enabled";
    private static final String ANSWER_TIMEOUT = "openframe.rmm.os-update.install.answer-timeout";
    private static final String STREAM_FLAG = "spring.cloud.stream.enabled";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context ->
                    context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(Connection.class, () -> mock(Connection.class))
            .withBean(ObjectMapper.class, () -> JsonMapper.builder().build())
            .withBean(NatsTopicMachineIdExtractor.class, () -> mock(NatsTopicMachineIdExtractor.class))
            .withBean(MachineRepository.class, () -> mock(MachineRepository.class))
            .withBean(DeviceOsReportParser.class, () -> mock(DeviceOsReportParser.class))
            .withBean(DeviceOsStateService.class, () -> mock(DeviceOsStateService.class))
            .withBean(OsUpdateService.class, () -> mock(OsUpdateService.class))
            .withBean(DeviceOsPendingUpdateService.class, () -> mock(DeviceOsPendingUpdateService.class))
            .withBean(OsUpdateOnDeviceService.class, () -> mock(OsUpdateOnDeviceService.class))
            .withBean(OsUpdateRestartPromptService.class, () -> mock(OsUpdateRestartPromptService.class))
            .withBean(OsUpdatePolicyStateService.class, () -> mock(OsUpdatePolicyStateService.class))
            .withBean(DeviceOsUpdateHistoryService.class, () -> mock(DeviceOsUpdateHistoryService.class))
            .withBean(DeviceOsUpdateHistoryLogService.class, () -> mock(DeviceOsUpdateHistoryLogService.class))
            .withBean(DeviceOsReportMetrics.class, () -> mock(DeviceOsReportMetrics.class))
            .withBean(OsUpdateStabilityService.class, () -> mock(OsUpdateStabilityService.class))
            .withBean(OsUpdateUnstableEpisodeService.class, () -> mock(OsUpdateUnstableEpisodeService.class))
            .withBean(OsUpdateUnstableNotificationService.class, () -> mock(OsUpdateUnstableNotificationService.class))
            .withBean(OsUpdateInstallMetrics.class, () -> mock(OsUpdateInstallMetrics.class))
            .withUserConfiguration(MachineOsUpdatesListener.class, DeviceOsReportFacade.class,
                    OsUpdateInstallScheduler.class, OsUpdateInstallResultListener.class,
                    OsUpdateRestartStatusListener.class);

    private final ApplicationContextRunner installRunner = new ApplicationContextRunner()
            .withInitializer(context ->
                    context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(OsUpdateOnDeviceRepository.class, () -> mock(OsUpdateOnDeviceRepository.class))
            .withBean(OsUpdateInstallRequestDeviceRepository.class,
                    () -> mock(OsUpdateInstallRequestDeviceRepository.class))
            .withBean(DeviceOsUpdateHistoryService.class, () -> mock(DeviceOsUpdateHistoryService.class))
            .withBean(TenantIdProvider.class, () -> mock(TenantIdProvider.class))
            .withBean(DeliveryTracker.class, () -> mock(DeliveryTracker.class))
            .withBean(DeliveryProperties.class, () -> mock(DeliveryProperties.class))
            .withBean(MachineRepository.class, () -> mock(MachineRepository.class))
            .withBean(OsUpdateRepository.class, () -> mock(OsUpdateRepository.class))
            .withBean(NotificationEmitter.class, () -> mock(NotificationEmitter.class))
            .withBean(OsUpdateInstallOutcomeService.class, () -> mock(OsUpdateInstallOutcomeService.class))
            .withBean(OsUpdateInstallMetrics.class, () -> mock(OsUpdateInstallMetrics.class))
            .withBean(AgentAudit.class, () -> mock(AgentAudit.class))
            .withUserConfiguration(OsUpdateOnDeviceService.class);

    private final ApplicationContextRunner autoUpdateRunner = new ApplicationContextRunner()
            .withInitializer(context ->
                    context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
            .withBean(OsUpdatePolicyRepository.class, () -> mock(OsUpdatePolicyRepository.class))
            .withBean(DeviceOsStateRepository.class, () -> mock(DeviceOsStateRepository.class))
            .withBean(MachineRepository.class, () -> mock(MachineRepository.class))
            .withBean(OsUpdateOnDeviceRepository.class, () -> mock(OsUpdateOnDeviceRepository.class))
            .withBean(OsUpdateInstallDispatchService.class, () -> mock(OsUpdateInstallDispatchService.class))
            .withBean(TenantIdProvider.class, () -> mock(TenantIdProvider.class))
            .withBean(OsUpdateInstallMetrics.class, () -> mock(OsUpdateInstallMetrics.class))
            .withUserConfiguration(OsUpdateInstallWindowService.class, OsUpdatePolicyInstallService.class,
                    OsUpdatePolicyInstallScheduler.class);

    @Test
    void osUpdateFlagAbsent_neitherTheListenerNorTheFacadeRuns() {
        runner.run(context -> assertThat(context)
                .hasNotFailed()
                .doesNotHaveBean(MachineOsUpdatesListener.class)
                .doesNotHaveBean(DeviceOsReportFacade.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "yes"})
    void osUpdateFlagAnythingButTrue_neitherTheListenerNorTheFacadeRuns(String value) {
        runner.withPropertyValues(FLAG + "=" + value).run(context -> assertThat(context)
                .hasNotFailed()
                .doesNotHaveBean(MachineOsUpdatesListener.class)
                .doesNotHaveBean(DeviceOsReportFacade.class));
    }

    @Test
    void osUpdateFlagOn_listenerAndFacadeRun() {
        runner.withPropertyValues(FLAG + "=true").run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(MachineOsUpdatesListener.class)
                .hasSingleBean(DeviceOsReportFacade.class));
    }

    @Test
    void osUpdateFlagAbsent_installSchedulerDoesNotRun() {
        runner.run(context -> assertThat(context)
                .hasNotFailed()
                .doesNotHaveBean(OsUpdateInstallScheduler.class));
    }

    @Test
    void osUpdateFlagOn_installSchedulerRuns() {
        runner.withPropertyValues(FLAG + "=true").run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(OsUpdateInstallScheduler.class));
    }

    @Test
    void osUpdateFlagAbsent_restartStatusListenerDoesNotRun() {
        runner.run(context -> assertThat(context)
                .hasNotFailed()
                .doesNotHaveBean(OsUpdateRestartStatusListener.class));
    }

    @Test
    void osUpdateFlagOn_restartStatusListenerRuns() {
        runner.withPropertyValues(FLAG + "=true").run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(OsUpdateRestartStatusListener.class));
    }

    @Test
    void osUpdateFlagAbsent_installResultListenerDoesNotRun() {
        runner.run(context -> assertThat(context)
                .hasNotFailed()
                .doesNotHaveBean(OsUpdateInstallResultListener.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "yes"})
    void osUpdateFlagAnythingButTrue_installResultListenerDoesNotRun(String value) {
        runner.withPropertyValues(FLAG + "=" + value).run(context -> assertThat(context)
                .hasNotFailed()
                .doesNotHaveBean(OsUpdateInstallResultListener.class));
    }

    @Test
    void osUpdateFlagOn_installResultListenerRuns() {
        runner.withPropertyValues(FLAG + "=true").run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(OsUpdateInstallResultListener.class));
    }

    @Test
    void osUpdateOnDeviceService_noAnswerTimeoutKey_waitsFiveHoursForTheAnswerOfTheDevice() {
        installRunner.run(context -> assertThat(context)
                .hasNotFailed()
                .getBean(OsUpdateOnDeviceService.class)
                .hasFieldOrPropertyWithValue("installAnswerTimeout", Duration.ofHours(5)));
    }

    @Test
    void osUpdateOnDeviceService_answerTimeoutKeySet_waitsThatLongForTheAnswerOfTheDevice() {
        installRunner.withPropertyValues(ANSWER_TIMEOUT + "=PT45M").run(context -> assertThat(context)
                .hasNotFailed()
                .getBean(OsUpdateOnDeviceService.class)
                .hasFieldOrPropertyWithValue("installAnswerTimeout", Duration.ofMinutes(45)));
    }

    @ParameterizedTest
    @ValueSource(strings = {FLAG + "=true", STREAM_FLAG + "=true"})
    void autoUpdate_onlyOneOfItsTwoFlagsOn_itsCronDoesNotRun(String flag) {
        autoUpdateRunner.withPropertyValues(flag).run(context -> assertThat(context)
                .hasNotFailed()
                .doesNotHaveBean(OsUpdatePolicyInstallScheduler.class)
                .doesNotHaveBean(OsUpdatePolicyInstallService.class));
    }

    @Test
    void autoUpdate_bothFlagsOn_itsCronRuns() {
        autoUpdateRunner.withPropertyValues(FLAG + "=true", STREAM_FLAG + "=true").run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(OsUpdatePolicyInstallScheduler.class)
                .hasSingleBean(OsUpdatePolicyInstallService.class));
    }
}
