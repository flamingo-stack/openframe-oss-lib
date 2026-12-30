package com.openframe.data.model.audit;

import com.openframe.data.document.tool.IntegratedTool;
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

    private static final IntegratedTool FLEET = IntegratedTool.builder().key("fleetmdm-server").build();
    private static final IntegratedTool MESH = IntegratedTool.builder().key("meshcentral-server").build();
    private static final String POLICIES_DELETE = "/api/v1/fleet/policies/delete";

    @ParameterizedTest
    @CsvSource({
            "PATCH,  /api/v1/fleet/policies/7,         /api/latest/fleet/policies/7",
            "PATCH,  /api/v1/fleet/queries/7,          /api/latest/fleet/queries/7",
            "DELETE, /api/latest/fleet/labels/id/7,    /api/latest/fleet/labels/7",
            "DELETE, /api/v1/fleet/queries/id/7,       /api/latest/fleet/queries/7",
            "PUT,    /api/v1/fleet/policies/7/hosts,   /api/latest/fleet/policies/7",
            "PUT,    /api/v1/fleet/queries/7/hosts,    /api/latest/fleet/queries/7"
    })
    void pathsToRead_callChangesOneRecord_namesThatRecord(String method, String toolPath, String recordPath) {
        // execution
        Optional<FleetProxyCall> call = FleetProxyCall.of(FLEET, method, toolPath, "{}");

        // verifications
        assertThat(call).map(FleetProxyCall::pathsToRead).contains(List.of(recordPath));
    }

    @Test
    void pathsToRead_severalPoliciesDeleted_readsAllPoliciesInOneCall() {
        // setup
        FleetProxyCall call = callOf(POLICIES_DELETE, "{\"ids\":[4,9,4]}");

        // execution
        List<String> paths = call.pathsToRead();

        // verifications
        assertThat(paths).containsExactly("/api/latest/fleet/policies");
    }

    @Test
    void pathsToRead_onePolicyDeleted_readsOnlyThatPolicy() {
        // setup
        FleetProxyCall call = callOf(POLICIES_DELETE, "{\"ids\":[4,4]}");

        // execution
        List<String> paths = call.pathsToRead();

        // verifications
        assertThat(paths).containsExactly("/api/latest/fleet/policies/4");
    }

    @Test
    void pathsToRead_liveQueryNamesNoRecord_readsNothing() {
        // setup
        FleetProxyCall call = callOf("/api/v1/fleet/queries/run", "{\"selected\":{\"hosts\":[1]}}");

        // execution
        List<String> paths = call.pathsToRead();

        // verifications
        assertThat(paths).isEmpty();
    }

    @Test
    void pathsToRead_fieldNamesInAnotherLetterCase_readsThemAsFleetDoes() {
        // setup
        FleetProxyCall call = callOf("/api/v1/fleet/queries/run", "{\"Query_ID\":5,\"Selected\":{\"LABELS\":[6]}}");

        // execution
        List<String> paths = call.pathsToRead();

        // verifications
        assertThat(paths).containsExactly("/api/latest/fleet/queries/5", "/api/latest/fleet/labels/6");
    }

    @ParameterizedTest
    @ValueSource(strings = {"query_id", "report_id"})
    void pathsToRead_liveQueryOnLabels_namesTheSavedQueryAndTheLabels(String savedQueryField) {
        // setup
        String body = "{\"%s\":5,\"selected\":{\"hosts\":[1],\"labels\":[6,8]}}".formatted(savedQueryField);
        FleetProxyCall call = callOf("/api/v1/fleet/queries/run", body);

        // execution
        List<String> paths = call.pathsToRead();

        // verifications
        assertThat(paths).containsExactly("/api/latest/fleet/queries/5", "/api/latest/fleet/labels");
    }

    @Test
    void of_samePathOfAnotherTool_isNoFleetCall() {
        // execution
        Optional<FleetProxyCall> call = FleetProxyCall.of(MESH, "PATCH", "/api/v1/fleet/policies/7", "{}");

        // verifications
        assertThat(call).isEmpty();
    }

    @Test
    void of_encodedPath_isStillTheFleetCall() {
        // execution
        Optional<FleetProxyCall> call = FleetProxyCall.of(FLEET, "PATCH", "/api/v1/fleet/policies%2F7", "{}");

        // verifications
        assertThat(call).isPresent();
    }

    @Test
    void of_callWithoutAnActionOfItsOwn_isNoFleetCall() {
        // execution
        Optional<FleetProxyCall> call = FleetProxyCall.of(FLEET, "PATCH", "/api/v1/fleet/policies/7/hosts", "{}");

        // verifications
        assertThat(call).isEmpty();
    }

    @Test
    void toAuditData_oneOfTwoPoliciesIsNotInTheList_describesEachPolicyByItsOwnRecord() {
        // setup
        FleetProxyCall call = callOf(POLICIES_DELETE, "{\"ids\":[4,9]}");
        Map<String, String> fleetBodiesBeforeChange = Map.of(
                "/api/latest/fleet/policies",
                "{\"policies\":[{\"id\":3,\"name\":\"Disk encrypted\"},{\"id\":9,\"name\":\"Firewall on\"}]}");

        // execution
        FleetAuditData auditData = call.toAuditData(new ToolAnswer(200, "{}"), fleetBodiesBeforeChange);

        // verifications
        assertThat(auditData.events(Map.of(), List.of())).extracting(AuditEntry::getTargetId, AuditEntry::getTargetName)
                .containsExactly(tuple("4", null), tuple("9", "Firewall on"));
    }

    @Test
    void toAuditData_onePolicyDeleted_describesItByItsRecord() {
        // setup
        FleetProxyCall call = callOf(POLICIES_DELETE, "{\"ids\":[9]}");
        Map<String, String> fleetBodiesBeforeChange = Map.of(
                "/api/latest/fleet/policies/9", "{\"policy\":{\"id\":9,\"name\":\"Firewall on\"}}");

        // execution
        FleetAuditData auditData = call.toAuditData(new ToolAnswer(200, "{}"), fleetBodiesBeforeChange);

        // verifications
        assertThat(auditData.events(Map.of(), List.of())).extracting(AuditEntry::getTargetId, AuditEntry::getTargetName)
                .containsExactly(tuple("9", "Firewall on"));
    }

    @Test
    void toAuditData_severalPoliciesDeleted_leavesOutTheDevicesOfOtherPolicies() {
        // setup
        FleetProxyCall call = callOf(POLICIES_DELETE, "{\"ids\":[4,9]}");
        Map<String, String> fleetBodiesBeforeChange = Map.of("/api/latest/fleet/policies", """
                {"policies":[{"id":3,"hosts_include_any":[{"id":1}]},{"id":4,"hosts_include_any":[{"id":2}]},
                {"id":9,"hosts_include_any":[{"id":5}]}]}""");

        // execution
        FleetAuditData auditData = call.toAuditData(new ToolAnswer(200, "{}"), fleetBodiesBeforeChange);

        // verifications
        assertThat(auditData.hostIds()).containsExactlyInAnyOrder("2", "5");
    }

    private static FleetProxyCall callOf(String toolPath, String body) {
        return FleetProxyCall.of(FLEET, "POST", toolPath, body).orElseThrow();
    }
}
