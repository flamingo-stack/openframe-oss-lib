package com.openframe.data.model.audit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class FleetProxyCallTest {

    private static final String POLICIES_DELETE = "/api/v1/fleet/policies/delete";
    private static final ToolAnswer DONE = new ToolAnswer(200, "{}");

    @ParameterizedTest
    @CsvSource({
            "PATCH,  /api/v1/fleet/policies/7,         /api/v1/fleet/policies/7",
            "PATCH,  /api/v1/fleet/queries/7,          /api/v1/fleet/queries/7",
            "DELETE, /api/latest/fleet/labels/id/7,    /api/latest/fleet/labels/7",
            "DELETE, /api/v1/fleet/queries/id/7,       /api/v1/fleet/queries/7",
            "PUT,    /api/v1/fleet/policies/7/hosts,   /api/v1/fleet/policies/7",
            "PUT,    /api/v1/fleet/queries/7/hosts,    /api/v1/fleet/queries/7"
    })
    void pathsToReadBefore_callChangesOneRecord_namesThatRecord(String method, String toolPath, String recordPath) {
        // execution
        Optional<FleetProxyCall> call = FleetProxyCall.of(method, toolPath, "{}");

        // verifications
        assertThat(call).map(FleetProxyCall::pathsToReadBefore).contains(List.of(recordPath));
    }

    @Test
    void pathsToReadBefore_severalPoliciesDeleted_namesEachPolicyOnce() {
        // setup
        FleetProxyCall call = callOf(POLICIES_DELETE, "{\"ids\":[4,9,4]}");

        // execution
        List<String> paths = call.pathsToReadBefore();

        // verifications
        assertThat(paths).containsExactly("/api/v1/fleet/policies/4", "/api/v1/fleet/policies/9");
    }

    @Test
    void pathsToReadBefore_textAfterTheJsonObject_readsTheObjectAsFleetDoes() {
        // setup
        FleetProxyCall call = callOf(POLICIES_DELETE, "{\"ids\":[4]} text");

        // execution
        List<String> paths = call.pathsToReadBefore();

        // verifications
        assertThat(paths).containsExactly("/api/v1/fleet/policies/4");
    }

    @Test
    void pathsToReadBefore_fieldNamesInAnotherLetterCase_readsThemAsFleetDoes() {
        // setup
        FleetProxyCall call = callOf("/api/v1/fleet/queries/run", "{\"Query_ID\":5,\"Selected\":{\"LABELS\":[6]}}");

        // execution
        List<String> paths = call.pathsToReadBefore();

        // verifications
        assertThat(paths).containsExactly("/api/v1/fleet/queries/5", "/api/v1/fleet/labels/6");
    }

    @ParameterizedTest
    @ValueSource(strings = {"query_id", "report_id"})
    void pathsToReadBefore_liveQueryOnLabels_namesTheSavedQueryAndTheLabels(String savedQueryField) {
        // setup
        String body = "{\"%s\":5,\"selected\":{\"hosts\":[1],\"labels\":[6,8]}}".formatted(savedQueryField);
        FleetProxyCall call = callOf("/api/v1/fleet/queries/run", body);

        // execution
        List<String> paths = call.pathsToReadBefore();

        // verifications
        assertThat(paths).containsExactly("/api/v1/fleet/queries/5", "/api/v1/fleet/labels/6",
                "/api/v1/fleet/labels/8");
    }

    @Test
    void of_lowercaseMethod_isStillTheFleetCall() {
        // execution
        Optional<FleetProxyCall> call = FleetProxyCall.of("patch", "/api/v1/fleet/policies/7", "{}");

        // verifications
        assertThat(call).isPresent();
    }

    @Test
    void of_encodedPath_isStillTheFleetCall() {
        // execution
        Optional<FleetProxyCall> call = FleetProxyCall.of("PATCH", "/api/v1/fleet/policies%2F7", "{}");

        // verifications
        assertThat(call).isPresent();
    }

    @Test
    void of_callWithoutAnActionOfItsOwn_isNoFleetCall() {
        // execution
        Optional<FleetProxyCall> call = FleetProxyCall.of("PATCH", "/api/v1/fleet/policies/7/hosts", "{}");

        // verifications
        assertThat(call).isEmpty();
    }

    @Test
    void finished_oneOfTwoPoliciesCouldNotBeRead_describesEachPolicyByItsOwnRecord() {
        // setup
        FleetProxyCall call = callOf(POLICIES_DELETE, "{\"ids\":[4,9]}");
        Map<String, String> bodyBeforeByPath = Map.of(
                "/api/v1/fleet/policies/9", "{\"policy\":{\"id\":9,\"name\":\"Firewall on\"}}");

        // execution
        FleetCallResult result = call.finished(DONE, bodyBeforeByPath);

        // verifications
        assertThat(result.entries(Map.of())).extracting(AuditEntry::getTargetId, AuditEntry::getTargetName)
                .containsExactly(tuple("4", null), tuple("9", "Firewall on"));
    }

    private static FleetProxyCall callOf(String toolPath, String body) {
        return FleetProxyCall.of("POST", toolPath, body).orElseThrow();
    }
}
