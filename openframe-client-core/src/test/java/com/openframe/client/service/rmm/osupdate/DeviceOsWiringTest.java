package com.openframe.client.service.rmm.osupdate;

import com.openframe.client.metrics.DeviceOsReportMetrics;
import com.openframe.client.listener.rmm.MachineOsUpdatesListener;
import com.openframe.client.listener.rmm.OsUpdateInstallResultListener;
import com.openframe.client.listener.rmm.OsUpdateRestartStatusListener;
import com.openframe.client.scheduler.OsUpdateInstallScheduler;
import com.openframe.client.service.NatsTopicMachineIdExtractor;
import com.openframe.client.service.rmm.osupdate.parser.DeviceOsReportParser;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateInstallRequestDeviceRepository;
import com.openframe.data.repository.rmm.osupdate.OsUpdateOnDeviceRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.delivery.config.DeliveryProperties;
import com.openframe.delivery.track.DeliveryTracker;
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

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(Connection.class, () -> mock(Connection.class))
            .withBean(ObjectMapper.class, () -> JsonMapper.builder().build())
            .withBean(NatsTopicMachineIdExtractor.class, () -> mock(NatsTopicMachineIdExtractor.class))
            .withBean(MachineRepository.class, () -> mock(MachineRepository.class))
            .withBean(DeviceOsReportParser.class, () -> mock(DeviceOsReportParser.class))
            .withBean(DeviceOsStateService.class, () -> mock(DeviceOsStateService.class))
            .withBean(OsUpdateService.class, () -> mock(OsUpdateService.class))
            .withBean(DeviceOsPendingUpdateService.class, () -> mock(DeviceOsPendingUpdateService.class))
            .withBean(OsUpdateOnDeviceService.class, () -> mock(OsUpdateOnDeviceService.class))
            .withBean(OsUpdateRestartNoticeService.class, () -> mock(OsUpdateRestartNoticeService.class))
            .withBean(DeviceOsUpdateHistoryService.class, () -> mock(DeviceOsUpdateHistoryService.class))
            .withBean(DeviceOsUpdateHistoryLogService.class, () -> mock(DeviceOsUpdateHistoryLogService.class))
            .withBean(DeviceOsReportMetrics.class, () -> mock(DeviceOsReportMetrics.class))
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
            .withUserConfiguration(OsUpdateOnDeviceService.class);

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
    void osUpdateOnDeviceService_noAnswerTimeoutKey_waitsThreeHoursForTheAnswerOfTheDevice() {
        installRunner.run(context -> assertThat(context)
                .hasNotFailed()
                .getBean(OsUpdateOnDeviceService.class)
                .hasFieldOrPropertyWithValue("installAnswerTimeout", Duration.ofHours(3)));
    }

    @Test
    void osUpdateOnDeviceService_answerTimeoutKeySet_waitsThatLongForTheAnswerOfTheDevice() {
        installRunner.withPropertyValues(ANSWER_TIMEOUT + "=PT45M").run(context -> assertThat(context)
                .hasNotFailed()
                .getBean(OsUpdateOnDeviceService.class)
                .hasFieldOrPropertyWithValue("installAnswerTimeout", Duration.ofMinutes(45)));
    }
}
