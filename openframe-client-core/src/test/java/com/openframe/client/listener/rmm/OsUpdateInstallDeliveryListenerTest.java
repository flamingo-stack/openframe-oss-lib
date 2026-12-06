package com.openframe.client.listener.rmm;

import com.openframe.client.service.rmm.osupdate.OsUpdateOnDeviceService;
import com.openframe.data.document.delivery.DeliveryFailure;
import com.openframe.data.document.delivery.DeliveryType;
import com.openframe.delivery.track.DeliveryDoneEvent;
import com.openframe.delivery.track.DeliveryFailedEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class OsUpdateInstallDeliveryListenerTest {

    private static final String REQUEST_ID = "request-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String REPORT_WON_THE_ROWS = "stale";
    private static final String MONGO_DOWN = "mongo down";

    @Mock private OsUpdateOnDeviceService osUpdateOnDeviceService;

    @InjectMocks private OsUpdateInstallDeliveryListener listener;

    @Test
    void onDeliveryDone_osUpdateInstall_installStartedForTheRequestAndMachine() {
        // setup
        DeliveryDoneEvent event = new DeliveryDoneEvent(DeliveryType.OS_UPDATE_INSTALL, REQUEST_ID, MACHINE_ID);

        // execution
        listener.onDeliveryDone(event);

        // verifications
        verify(osUpdateOnDeviceService).startInstall(REQUEST_ID, MACHINE_ID);
    }

    @ParameterizedTest
    @EnumSource(value = DeliveryType.class, mode = EnumSource.Mode.EXCLUDE, names = "OS_UPDATE_INSTALL")
    void onDeliveryDone_otherDeliveryType_ignored(DeliveryType type) {
        // setup
        DeliveryDoneEvent event = new DeliveryDoneEvent(type, REQUEST_ID, MACHINE_ID);

        // execution
        listener.onDeliveryDone(event);

        // verifications
        verifyNoInteractions(osUpdateOnDeviceService);
    }

    @Test
    void onDeliveryDone_reportWonTheRowsOnce_installStartedAgain() {
        // setup
        DeliveryDoneEvent event = new DeliveryDoneEvent(DeliveryType.OS_UPDATE_INSTALL, REQUEST_ID, MACHINE_ID);
        doThrow(new OptimisticLockingFailureException(REPORT_WON_THE_ROWS))
                .doNothing()
                .when(osUpdateOnDeviceService).startInstall(REQUEST_ID, MACHINE_ID);

        // execution
        assertThatCode(() -> listener.onDeliveryDone(event)).doesNotThrowAnyException();

        // verifications
        verify(osUpdateOnDeviceService, times(2)).startInstall(REQUEST_ID, MACHINE_ID);
    }

    @Test
    void onDeliveryDone_reportWinsTheRowsTwice_swallowedAfterTheSecondTry() {
        // setup
        DeliveryDoneEvent event = new DeliveryDoneEvent(DeliveryType.OS_UPDATE_INSTALL, REQUEST_ID, MACHINE_ID);
        doThrow(new OptimisticLockingFailureException(REPORT_WON_THE_ROWS))
                .when(osUpdateOnDeviceService).startInstall(REQUEST_ID, MACHINE_ID);

        // execution
        assertThatCode(() -> listener.onDeliveryDone(event)).doesNotThrowAnyException();

        // verifications
        verify(osUpdateOnDeviceService, times(2)).startInstall(REQUEST_ID, MACHINE_ID);
    }

    @Test
    void onDeliveryDone_startInstallThrows_swallowedWithoutASecondTry() {
        // setup
        DeliveryDoneEvent event = new DeliveryDoneEvent(DeliveryType.OS_UPDATE_INSTALL, REQUEST_ID, MACHINE_ID);
        doThrow(new IllegalStateException(MONGO_DOWN))
                .when(osUpdateOnDeviceService).startInstall(REQUEST_ID, MACHINE_ID);

        // execution
        assertThatCode(() -> listener.onDeliveryDone(event)).doesNotThrowAnyException();

        // verifications
        verify(osUpdateOnDeviceService).startInstall(REQUEST_ID, MACHINE_ID);
    }

    @Test
    void onDeliveryFailed_osUpdateInstall_undeliveredCommandFailedForTheRequestAndMachine() {
        // setup
        DeliveryFailedEvent event = new DeliveryFailedEvent(
                DeliveryType.OS_UPDATE_INSTALL, REQUEST_ID, MACHINE_ID, DeliveryFailure.EXHAUSTED);

        // execution
        listener.onDeliveryFailed(event);

        // verifications
        verify(osUpdateOnDeviceService).failUndelivered(REQUEST_ID, MACHINE_ID);
    }

    @ParameterizedTest
    @EnumSource(value = DeliveryType.class, mode = EnumSource.Mode.EXCLUDE, names = "OS_UPDATE_INSTALL")
    void onDeliveryFailed_otherDeliveryType_ignored(DeliveryType type) {
        // setup
        DeliveryFailedEvent event = new DeliveryFailedEvent(type, REQUEST_ID, MACHINE_ID, DeliveryFailure.EXHAUSTED);

        // execution
        listener.onDeliveryFailed(event);

        // verifications
        verifyNoInteractions(osUpdateOnDeviceService);
    }

    @Test
    void onDeliveryFailed_reportWonTheRowsOnce_undeliveredCommandFailedAgain() {
        // setup
        DeliveryFailedEvent event = new DeliveryFailedEvent(
                DeliveryType.OS_UPDATE_INSTALL, REQUEST_ID, MACHINE_ID, DeliveryFailure.OFFLINE);
        doThrow(new OptimisticLockingFailureException(REPORT_WON_THE_ROWS))
                .doNothing()
                .when(osUpdateOnDeviceService).failUndelivered(REQUEST_ID, MACHINE_ID);

        // execution
        assertThatCode(() -> listener.onDeliveryFailed(event)).doesNotThrowAnyException();

        // verifications
        verify(osUpdateOnDeviceService, times(2)).failUndelivered(REQUEST_ID, MACHINE_ID);
    }

    @Test
    void onDeliveryFailed_failUndeliveredThrows_swallowedWithoutASecondTry() {
        // setup
        DeliveryFailedEvent event = new DeliveryFailedEvent(
                DeliveryType.OS_UPDATE_INSTALL, REQUEST_ID, MACHINE_ID, DeliveryFailure.TIMEOUT);
        doThrow(new IllegalStateException(MONGO_DOWN))
                .when(osUpdateOnDeviceService).failUndelivered(REQUEST_ID, MACHINE_ID);

        // execution
        assertThatCode(() -> listener.onDeliveryFailed(event)).doesNotThrowAnyException();

        // verifications
        verify(osUpdateOnDeviceService).failUndelivered(REQUEST_ID, MACHINE_ID);
    }
}
