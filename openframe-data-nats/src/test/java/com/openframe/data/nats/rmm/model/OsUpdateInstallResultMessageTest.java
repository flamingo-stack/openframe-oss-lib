package com.openframe.data.nats.rmm.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateInstallResultMessageTest {

    private final JsonMapper jsonMapper = new JsonMapper();

    @Test
    void failedResult_readByTheFieldNamesOfTheWire() {
        // setup
        String payload = "{\"requestId\":\"request-1\",\"identifier\":\"kb-1\",\"outcome\":\"FAILED\","
                + "\"errorCode\":\"0x80070002\"}";

        // execution
        OsUpdateInstallResultMessage osUpdateInstallResultMessage =
                jsonMapper.readValue(payload, OsUpdateInstallResultMessage.class);

        // verifications
        assertThat(osUpdateInstallResultMessage)
                .extracting(OsUpdateInstallResultMessage::getRequestId, OsUpdateInstallResultMessage::getIdentifier,
                        OsUpdateInstallResultMessage::getOutcome, OsUpdateInstallResultMessage::getErrorCode)
                .containsExactly("request-1", "kb-1", OsUpdateInstallResultMessage.Outcome.FAILED, "0x80070002");
    }

    @ParameterizedTest
    @EnumSource(OsUpdateInstallResultMessage.Outcome.class)
    void everyOutcome_readByItsName(OsUpdateInstallResultMessage.Outcome outcome) {
        // setup
        String payload = "{\"requestId\":\"request-1\",\"identifier\":\"kb-1\",\"outcome\":\"" + outcome + "\"}";

        // execution
        OsUpdateInstallResultMessage osUpdateInstallResultMessage =
                jsonMapper.readValue(payload, OsUpdateInstallResultMessage.class);

        // verifications
        assertThat(osUpdateInstallResultMessage.getOutcome()).isEqualTo(outcome);
    }

    @Test
    void resultWithoutACode_codeReadAsNull() {
        // setup
        String payload = "{\"requestId\":\"request-1\",\"identifier\":\"kb-1\",\"outcome\":\"INSTALLED\"}";

        // execution
        OsUpdateInstallResultMessage osUpdateInstallResultMessage =
                jsonMapper.readValue(payload, OsUpdateInstallResultMessage.class);

        // verifications
        assertThat(osUpdateInstallResultMessage.getErrorCode()).isNull();
    }

    @Test
    void outcomeTheBackendDoesNotKnow_readAsNullAndTheRestOfTheResultStays() {
        // setup
        String payload = "{\"requestId\":\"request-1\",\"identifier\":\"kb-1\",\"outcome\":\"SUPERSEDED\"}";

        // execution
        OsUpdateInstallResultMessage osUpdateInstallResultMessage =
                jsonMapper.readValue(payload, OsUpdateInstallResultMessage.class);

        // verifications
        assertThat(osUpdateInstallResultMessage.getOutcome()).isNull();
        assertThat(osUpdateInstallResultMessage.getIdentifier()).isEqualTo("kb-1");
    }

    @Test
    void fieldsTheBackendDoesNotKnow_ignored() {
        // setup
        String payload = "{\"requestId\":\"request-1\",\"identifier\":\"kb-1\",\"outcome\":\"RESTART_PENDING\","
                + "\"at\":\"yesterday\",\"delivery\":{\"type\":\"OS_UPDATE_INSTALL\"}}";

        // execution
        OsUpdateInstallResultMessage osUpdateInstallResultMessage =
                jsonMapper.readValue(payload, OsUpdateInstallResultMessage.class);

        // verifications
        assertThat(osUpdateInstallResultMessage.getOutcome())
                .isEqualTo(OsUpdateInstallResultMessage.Outcome.RESTART_PENDING);
    }
}
