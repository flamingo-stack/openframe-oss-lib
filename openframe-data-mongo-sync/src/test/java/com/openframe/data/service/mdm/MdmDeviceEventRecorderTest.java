package com.openframe.data.service.mdm;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.MdmDeviceEventEntry;
import com.openframe.data.document.mdm.MdmDeviceEventType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class MdmDeviceEventRecorderTest {

    @Mock private MongoTemplate mongoTemplate;
    @Captor private ArgumentCaptor<MdmDeviceEventEntry> stored;
    @InjectMocks private MdmDeviceEventRecorder recorder;

    @Test
    void recordView_storesWhatWasViewedByWhomAndWhen() {
        // setup
        Machine machine = new Machine();
        machine.setTenantId("tenant-1");
        machine.setMachineId("machine-1");
        Instant viewedAt = Instant.parse("2026-12-28T10:00:00Z");

        // execution
        recorder.recordView(machine, MdmDeviceEventType.UNLOCK_PIN_VIEWED, "user-1", viewedAt);

        // verifications
        verify(mongoTemplate).insert(stored.capture());
        MdmDeviceEventEntry view = stored.getValue();
        assertThat(view.getId()).isNotBlank();
        assertThat(view.getTenantId()).isEqualTo("tenant-1");
        assertThat(view.getMachineId()).isEqualTo("machine-1");
        assertThat(view.getType()).isEqualTo(MdmDeviceEventType.UNLOCK_PIN_VIEWED);
        assertThat(view.getAt()).isEqualTo(viewedAt);
        assertThat(view.getByUserId()).isEqualTo("user-1");
        assertThat(view.getDetail()).isNull();
    }
}
