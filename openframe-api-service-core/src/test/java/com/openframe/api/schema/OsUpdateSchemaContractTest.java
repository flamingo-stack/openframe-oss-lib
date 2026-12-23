package com.openframe.api.schema;

import com.openframe.api.dto.rmm.osupdate.OsUpdateSeverityFilter;
import com.openframe.data.document.rmm.osupdate.MacosUpdatePresence;
import com.openframe.data.document.rmm.osupdate.OsPatchState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsRebootPending;
import com.openframe.data.document.rmm.osupdate.OsUpdateAuthorization;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityReasonType;
import com.openframe.data.document.rmm.osupdate.OsUpdateStabilityStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateListConfidence;
import com.openframe.data.document.rmm.osupdate.OsUpdateManageabilityState;
import com.openframe.data.document.rmm.osupdate.OsUpdateOperation;
import com.openframe.data.document.rmm.osupdate.OsUpdateRebootBehavior;
import com.openframe.data.document.rmm.osupdate.OsUpdateScanState;
import com.openframe.data.document.rmm.osupdate.OsUpdateSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateType;
import graphql.language.AstPrinter;
import graphql.language.EnumTypeDefinition;
import graphql.language.EnumValueDefinition;
import graphql.language.FieldDefinition;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputValueDefinition;
import graphql.language.ObjectTypeDefinition;
import graphql.language.ObjectTypeExtensionDefinition;
import graphql.language.Type;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class OsUpdateSchemaContractTest {

    private static TypeDefinitionRegistry schema;

    @BeforeAll
    static void readTheSchemaFilesOfTheModule() throws IOException {
        schema = new TypeDefinitionRegistry();
        SchemaParser parser = new SchemaParser();
        Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath:schema/*.graphqls");
        for (Resource file : files) {
            schema.merge(parser.parse(file.getContentAsString(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void deviceOsState_rootQueryByMachineId_nullableForADeviceThatNeverReported() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("deviceOsState");

        // verifications
        assertThat(query).as("Query.deviceOsState").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(Map.of("machineId", "String!"));
        assertThat(print(query.get().getType())).isEqualTo("DeviceOsState");
    }

    @Test
    void deviceOsUpdates_listOfTheDevice_notPaginatedWithExactlyTheFieldsOfTheUpdatesTable() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("deviceOsUpdates");

        // verifications
        assertThat(query).as("Query.deviceOsUpdates").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(Map.of("machineId", "String!"));
        assertThat(print(query.get().getType())).isEqualTo("[DeviceOsUpdate!]!");
        assertThat(fields("DeviceOsUpdate")).containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                Map.entry("identifier", "String!"),
                Map.entry("osUpdate", "OsUpdate"),
                Map.entry("title", "String"),
                Map.entry("status", "OsUpdateOnDeviceStatus!"),
                Map.entry("pendingSince", "Instant"),
                Map.entry("installedAt", "Instant"),
                Map.entry("lastInstallFailedAt", "Instant"),
                Map.entry("lastInstallErrorCode", "String"),
                Map.entry("stability", "OsUpdateStability"),
                Map.entry("kbArticleIds", "[String!]!"),
                Map.entry("failedInstallCount", "Int!")));
    }

    @Test
    void deviceOsUpdatesConnection_forwardPagedConnectionOfTheUpdatesOfTheDeviceWithAFilterAndASort() {
        // setup
        Map<String, String> expectedArguments = Map.of(
                "machineId", "String!",
                "filter", "DeviceOsUpdateFilterInput",
                "sort", "SortInput",
                "first", "Int",
                "after", "String");

        // execution
        Optional<FieldDefinition> query = queryField("deviceOsUpdatesConnection");

        // verifications
        assertThat(query).as("Query.deviceOsUpdatesConnection").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(query.get().getType())).isEqualTo("DeviceOsUpdateConnection!");
        assertThat(fields("DeviceOsUpdateConnection")).containsExactlyInAnyOrderEntriesOf(
                Map.of("edges", "[DeviceOsUpdateEdge!]!", "pageInfo", "PageInfo!"));
        assertThat(fields("DeviceOsUpdateEdge")).containsExactlyInAnyOrderEntriesOf(
                Map.of("node", "DeviceOsUpdate!", "cursor", "String!"));
        assertThat(inputFields("DeviceOsUpdateFilterInput")).containsExactlyInAnyOrderEntriesOf(
                Map.of("statuses", "[OsUpdateOnDeviceStatus!]"));
    }

    @Test
    void deviceOsUpdateFilters_statusOptionsOfTheSameFilterAsTheUpdatesOfTheDevice() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("deviceOsUpdateFilters");

        // verifications
        assertThat(query).as("Query.deviceOsUpdateFilters").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(
                Map.of("machineId", "String!", "filter", "DeviceOsUpdateFilterInput"));
        assertThat(print(query.get().getType())).isEqualTo("DeviceOsUpdateFilters!");
        assertThat(fields("DeviceOsUpdateFilters")).containsExactlyInAnyOrderEntriesOf(
                Map.of("statuses", "[OsUpdateFilterOption!]!", "filteredCount", "Int!"));
    }

    @Test
    void osUpdatePolicies_optionalFilterAndSortStillAList() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("osUpdatePolicies");

        // verifications
        assertThat(query).as("Query.osUpdatePolicies").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(
                Map.of("filter", "OsUpdatePolicyFilterInput", "sort", "SortInput"));
        assertThat(print(query.get().getType())).isEqualTo("[OsUpdatePolicy!]!");
        assertThat(inputFields("OsUpdatePolicyFilterInput")).containsExactlyInAnyOrderEntriesOf(
                Map.of("osProductTypes", "[OsProductType!]", "withoutOsProductType", "Boolean",
                        "organizationIds", "[String!]"));
    }

    @Test
    void osUpdatePolicyFilters_typeAndOrganizationOptionsOfTheSameFilterAsThePolicies() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("osUpdatePolicyFilters");

        // verifications
        assertThat(query).as("Query.osUpdatePolicyFilters").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(
                Map.of("filter", "OsUpdatePolicyFilterInput"));
        assertThat(print(query.get().getType())).isEqualTo("OsUpdatePolicyFilters!");
        assertThat(fields("OsUpdatePolicyFilters")).containsExactlyInAnyOrderEntriesOf(Map.of(
                "osProductTypes", "[OsUpdateFilterOption!]!",
                "withoutOsProductTypeCount", "Int!",
                "organizationIds", "[OsUpdateFilterOption!]!",
                "filteredCount", "Int!"));
    }

    @Test
    void deviceOsPendingUpdates_listOfTheDevice_notPaginated() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("deviceOsPendingUpdates");

        // verifications
        assertThat(query).as("Query.deviceOsPendingUpdates").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(Map.of("machineId", "String!"));
        assertThat(print(query.get().getType())).isEqualTo("[DeviceOsPendingUpdate!]!");
    }

    @Test
    void deviceOsUpdateHistory_forwardPagedConnectionOfHistoryEntries() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("deviceOsUpdateHistory");

        // verifications
        assertThat(query).as("Query.deviceOsUpdateHistory").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(
                Map.of("machineId", "String!", "first", "Int", "after", "String"));
        assertThat(print(query.get().getType())).isEqualTo("DeviceOsUpdateHistoryConnection!");
        assertThat(fields("DeviceOsUpdateHistoryConnection")).containsExactlyInAnyOrderEntriesOf(
                Map.of("edges", "[DeviceOsUpdateHistoryEdge!]!", "pageInfo", "PageInfo!"));
        assertThat(fields("DeviceOsUpdateHistoryEdge")).containsExactlyInAnyOrderEntriesOf(
                Map.of("node", "DeviceOsUpdateHistoryEntry!", "cursor", "String!"));
    }

    @Test
    void osUpdates_forwardPagedConnectionOfTheTenantsUpdatesWithAnOptionalFilter() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("osUpdates");

        // verifications
        assertThat(query).as("Query.osUpdates").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(
                Map.of("filter", "OsUpdateFilterInput", "sort", "SortInput", "first", "Int", "after", "String"));
        assertThat(print(query.get().getType())).isEqualTo("OsUpdateConnection!");
        assertThat(fields("OsUpdateConnection")).containsExactlyInAnyOrderEntriesOf(
                Map.of("edges", "[OsUpdateEdge!]!", "pageInfo", "PageInfo!"));
        assertThat(fields("OsUpdateEdge")).containsExactlyInAnyOrderEntriesOf(
                Map.of("node", "OsUpdate!", "cursor", "String!"));
        assertThat(inputFields("OsUpdateFilterInput")).containsExactlyInAnyOrderEntriesOf(Map.of(
                "platform", "OsPlatform",
                "classifications", "[OsUpdateClassification!]",
                "severities", "[OsUpdateSeverityFilter!]",
                "search", "String",
                "organizationIds", "[String!]"));
    }

    @Test
    void osUpdate_rootQueryById_nullableForAnUpdateTheTenantDoesNotHave() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("osUpdate");

        // verifications
        assertThat(query).as("Query.osUpdate").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(Map.of("id", "ID!"));
        assertThat(print(query.get().getType())).isEqualTo("OsUpdate");
    }

    @Test
    void osUpdateDevices_forwardPagedConnectionOfTheDevicesWithAFilterAndASort() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("osUpdateDevices");

        // verifications
        assertThat(query).as("Query.osUpdateDevices").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(Map.of(
                "osUpdateId", "ID!", "filter", "OsUpdateDeviceFilterInput", "sort", "SortInput", "first", "Int",
                "after", "String"));
        assertThat(inputFields("OsUpdateDeviceFilterInput")).containsExactlyInAnyOrderEntriesOf(Map.of(
                "statuses", "[OsUpdateOnDeviceStatus!]", "organizationIds", "[String!]"));
        assertThat(print(query.get().getType())).isEqualTo("OsUpdateOnDeviceConnection!");
        assertThat(fields("OsUpdateOnDeviceConnection")).containsExactlyInAnyOrderEntriesOf(
                Map.of("edges", "[OsUpdateOnDeviceEdge!]!", "pageInfo", "PageInfo!"));
        assertThat(fields("OsUpdateOnDeviceEdge")).containsExactlyInAnyOrderEntriesOf(
                Map.of("node", "OsUpdateOnDevice!", "cursor", "String!"));
        assertThat(fields("OsUpdateOnDevice")).containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                Map.entry("machineId", "String!"),
                Map.entry("status", "OsUpdateOnDeviceStatus!"),
                Map.entry("pendingSince", "Instant"),
                Map.entry("installedAt", "Instant"),
                Map.entry("lastInstallFailedAt", "Instant"),
                Map.entry("lastInstallErrorCode", "String"),
                Map.entry("lastScanAt", "Instant"),
                Map.entry("scanState", "OsUpdateScanState"),
                Map.entry("stability", "OsUpdateStability"),
                Map.entry("machine", "Machine"),
                Map.entry("failedInstallCount", "Int!")));
    }

    @Test
    void osUpdateDeviceFilters_optionsOfTheSameFilterAsTheDeviceList() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("osUpdateDeviceFilters");

        // verifications
        assertThat(query).as("Query.osUpdateDeviceFilters").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(
                Map.of("osUpdateId", "ID!", "filter", "OsUpdateDeviceFilterInput"));
        assertThat(print(query.get().getType())).isEqualTo("OsUpdateDeviceFilters!");
        assertThat(fields("OsUpdateDeviceFilters")).containsExactlyInAnyOrderEntriesOf(Map.of(
                "statuses", "[OsUpdateFilterOption!]!",
                "organizationIds", "[OsUpdateFilterOption!]!",
                "filteredCount", "Int!",
                "notManageableDeviceCount", "Int!"));
    }

    @Test
    void osUpdate_exactlyItsFieldsWithItsDeviceCounts() {
        // setup
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("id", "ID!");
        expected.put("platform", "OsPlatform!");
        expected.put("identifier", "String!");
        expected.put("displayName", "String");
        expected.put("displayVersion", "String");
        expected.put("kbArticleIds", "[String!]!");
        expected.put("releaseNotesUrl", "String");
        expected.put("severity", "OsUpdateSeverity");
        expected.put("categories", "[String!]!");
        expected.put("categoryIds", "[String!]!");
        expected.put("updateType", "OsUpdateType");
        expected.put("classification", "OsUpdateClassification");
        expected.put("cveIds", "[String!]!");
        expected.put("publishedAt", "Instant");
        expected.put("sizeBytes", "Long");
        expected.put("rebootBehavior", "OsUpdateRebootBehavior");
        expected.put("browseOnly", "Boolean");
        expected.put("exploited", "Boolean");
        expected.put("cvssScore", "Float");
        expected.put("enrichedAt", "Instant");
        expected.put("firstSeenAt", "Instant!");
        expected.put("skippedAt", "Instant");
        expected.put("skippedByUser", "User");
        expected.put("pendingDeviceCount", "Int!");
        expected.put("installedDeviceCount", "Int!");
        expected.put("failedDeviceCount", "Int!");
        expected.put("osProductNames", "[String!]!");
        expected.put("stability", "OsUpdateTenantStability!");

        // execution
        Map<String, String> osUpdate = fields("OsUpdate");

        // verifications
        assertThat(osUpdate).containsExactlyInAnyOrderEntriesOf(expected);
    }

    @Test
    void installAndRetryMutations_takeTheInstallInputAndReturnTheInstallRequest() {
        // setup
        Map<String, String> expectedArguments = Map.of("input", "OsUpdateInstallInput!");
        Map<String, String> expectedInputFields =
                Map.of("machineId", "String", "osUpdateId", "ID", "organizationIds", "[String!]");
        Map<String, String> expectedRequestFields =
                Map.of("id", "ID!", "deviceCount", "Int!", "createdAt", "Instant!");

        // execution
        FieldDefinition installOsUpdates = mutationField("installOsUpdates").orElseThrow();
        FieldDefinition retryFailedOsUpdates = mutationField("retryFailedOsUpdates").orElseThrow();

        // verifications
        assertThat(arguments(installOsUpdates)).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(installOsUpdates.getType())).isEqualTo("OsUpdateInstallRequest!");
        assertThat(arguments(retryFailedOsUpdates)).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(retryFailedOsUpdates.getType())).isEqualTo("OsUpdateInstallRequest!");
        assertThat(inputFields("OsUpdateInstallInput")).containsExactlyInAnyOrderEntriesOf(expectedInputFields);
        assertThat(fields("OsUpdateInstallRequest")).containsExactlyInAnyOrderEntriesOf(expectedRequestFields);
    }

    @Test
    void skipAndUnskipMutations_takeTheIdOfTheUpdateAndReturnTheUpdate() {
        // setup
        Map<String, String> expectedArguments = Map.of("id", "ID!");

        // execution
        FieldDefinition skipOsUpdate = mutationField("skipOsUpdate").orElseThrow();
        FieldDefinition unskipOsUpdate = mutationField("unskipOsUpdate").orElseThrow();

        // verifications
        assertThat(arguments(skipOsUpdate)).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(skipOsUpdate.getType())).isEqualTo("OsUpdate!");
        assertThat(arguments(unskipOsUpdate)).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(unskipOsUpdate.getType())).isEqualTo("OsUpdate!");
    }

    @Test
    void osUpdateInstallPreview_updatesTheInstallInputWouldSendWithTheOnlineAndOfflineDeviceCounts() {
        // setup
        Map<String, String> expectedArguments = Map.of("input", "OsUpdateInstallInput!");
        Map<String, String> expectedPreviewFields = Map.of(
                "updates", "[OsUpdateInstallPreviewUpdate!]!",
                "deviceCount", "Int!",
                "onlineDeviceCount", "Int!",
                "offlineDeviceCount", "Int!");
        Map<String, String> expectedPreviewUpdateFields =
                Map.of("identifier", "String!", "osUpdate", "OsUpdate", "deviceCount", "Int!");

        // execution
        Optional<FieldDefinition> query = queryField("osUpdateInstallPreview");
        Optional<FieldDefinition> retryQuery = queryField("osUpdateRetryFailedPreview");

        // verifications
        assertThat(query).as("Query.osUpdateInstallPreview").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(query.get().getType())).isEqualTo("OsUpdateInstallPreview!");
        assertThat(retryQuery).as("Query.osUpdateRetryFailedPreview").isPresent();
        assertThat(arguments(retryQuery.get())).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(retryQuery.get().getType())).isEqualTo("OsUpdateInstallPreview!");
        assertThat(fields("OsUpdateInstallPreview")).containsExactlyInAnyOrderEntriesOf(expectedPreviewFields);
        assertThat(fields("OsUpdateInstallPreviewUpdate"))
                .containsExactlyInAnyOrderEntriesOf(expectedPreviewUpdateFields);
    }

    @Test
    void osUpdateFilters_optionsOfTheSameFilterAsTheList() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("osUpdateFilters");

        // verifications
        assertThat(query).as("Query.osUpdateFilters").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(Map.of("filter", "OsUpdateFilterInput"));
        assertThat(print(query.get().getType())).isEqualTo("OsUpdateFilters!");
        assertThat(fields("OsUpdateFilters")).containsExactlyInAnyOrderEntriesOf(Map.of(
                "classifications", "[OsUpdateFilterOption!]!",
                "severities", "[OsUpdateFilterOption!]!",
                "filteredCount", "Int!"));
        assertThat(fields("OsUpdateFilterOption")).containsExactlyInAnyOrderEntriesOf(
                Map.of("value", "String!", "label", "String!", "count", "Int!"));
    }

    @Test
    void osUpdateSeverityFilter_everyStoredSeverityInItsOrderThenNone() {
        // setup
        List<String> expected = new ArrayList<>(Arrays.stream(OsUpdateSeverity.values()).map(Enum::name).toList());
        expected.add("NONE");

        // execution
        List<String> severityFilterValues = enumValues("OsUpdateSeverityFilter");

        // verifications
        assertThat(severityFilterValues).containsExactlyElementsOf(expected);
    }

    @Test
    void osUpdatePolicyDeviceCounts_countsOfTheOrganizationsAskedFor() {
        // setup
        Map<String, String> expectedFields = Map.of(
                "deviceCount", "Int!",
                "enabledPolicyDeviceCount", "Int!",
                "enabledPolicyCount", "Int!",
                "disabledPolicyDeviceCount", "Int!",
                "noPolicyDeviceCount", "Int!",
                "notManageableDeviceCount", "Int!");

        // execution
        Optional<FieldDefinition> query = queryField("osUpdatePolicyDeviceCounts");

        // verifications
        assertThat(query).as("Query.osUpdatePolicyDeviceCounts").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(Map.of("organizationIds", "[String!]"));
        assertThat(print(query.get().getType())).isEqualTo("OsUpdatePolicyDeviceCounts!");
        assertThat(fields("OsUpdatePolicyDeviceCounts")).containsExactlyInAnyOrderEntriesOf(expectedFields);
    }

    @Test
    void queryOfTheEarlierDesign_notInTheSchema() {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField("deviceOsReport");

        // verifications
        assertThat(query).as("Query.deviceOsReport").isEmpty();
    }

    @Test
    void deviceOsState_exactlyTheFieldsOfTheOsTab() {
        // setup
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("platform", "OsPlatform");
        expected.put("osVersion", "String");
        expected.put("osBuild", "String");
        expected.put("osProductName", "String");
        expected.put("osProductType", "OsProductType");
        expected.put("scanState", "OsUpdateScanState");
        expected.put("lastScanAt", "Instant");
        expected.put("pendingUpdatesConfidence", "OsUpdateListConfidence");
        expected.put("patchState", "OsPatchState");
        expected.put("rebootPending", "OsRebootPending");
        expected.put("rebootPendingSince", "Instant");
        expected.put("restartPrompt", "OsUpdateRestartPrompt");
        expected.put("manageability", "OsUpdateManageability");
        expected.put("osUpdateAuthorization", "OsUpdateAuthorization");
        expected.put("lastOsInstall", "LastOsInstall");
        expected.put("osUpdateInstall", "Boolean");
        expected.put("windowsStabilityIndex", "Float");
        expected.put("endOfSupportAt", "Date");
        expected.put("supportEnded", "Boolean");
        expected.put("reportedAt", "Instant");
        expected.put("receivedAt", "Instant!");

        // execution
        Map<String, String> osState = fields("DeviceOsState");

        // verifications
        assertThat(osState).containsExactlyInAnyOrderEntriesOf(expected);
    }

    @Test
    void machineOsProductType_extensionOfMachine_nullable() {
        // setup

        // execution
        Optional<FieldDefinition> osProductType = extensionField("Machine", "osProductType");

        // verifications
        assertThat(osProductType).as("Machine.osProductType").isPresent();
        assertThat(print(osProductType.get().getType())).isEqualTo("OsProductType");
    }

    @Test
    void restartPrompt_exactlyItsFields() {
        // setup
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("firstAskedAt", "Instant!");
        expected.put("deadlineAt", "Instant");
        expected.put("postponeCount", "Int!");
        expected.put("lastPostponedAt", "Instant");
        expected.put("askAgainAt", "Instant");

        // execution
        Map<String, String> restartPrompt = fields("OsUpdateRestartPrompt");

        // verifications
        assertThat(restartPrompt).containsExactlyInAnyOrderEntriesOf(expected);
    }

    @Test
    void manageabilityAndLastOsInstall_exactlyTheirFields() {
        // setup

        // execution
        Map<String, String> manageability = fields("OsUpdateManageability");
        Map<String, String> lastOsInstall = fields("LastOsInstall");

        // verifications
        assertThat(manageability).containsExactlyInAnyOrderEntriesOf(
                Map.of("state", "OsUpdateManageabilityState", "reasons", "[String!]!"));
        assertThat(lastOsInstall).containsExactlyInAnyOrderEntriesOf(Map.of(
                "identifier", "String",
                "displayName", "String",
                "displayVersion", "String",
                "installedAt", "Instant!"));
    }

    @Test
    void deviceOsPendingUpdate_exactlyItsFields() {
        // setup
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("identifier", "String!");
        expected.put("displayName", "String");
        expected.put("displayVersion", "String");
        expected.put("kbArticleIds", "[String!]!");
        expected.put("severity", "OsUpdateSeverity");
        expected.put("categories", "[String!]!");
        expected.put("categoryIds", "[String!]!");
        expected.put("updateType", "OsUpdateType");
        expected.put("classification", "OsUpdateClassification");
        expected.put("cveIds", "[String!]!");
        expected.put("publishedAt", "Instant");
        expected.put("sizeBytes", "Long");
        expected.put("rebootBehavior", "OsUpdateRebootBehavior");
        expected.put("browseOnly", "Boolean");
        expected.put("exploited", "Boolean");
        expected.put("enrichedAt", "Instant");
        expected.put("discoveredAt", "Instant!");
        expected.put("downloaded", "Boolean");
        expected.put("macosPresence", "MacosUpdatePresence");

        // execution
        Map<String, String> pendingUpdate = fields("DeviceOsPendingUpdate");

        // verifications
        assertThat(pendingUpdate).containsExactlyInAnyOrderEntriesOf(expected);
    }

    @Test
    void deviceOsUpdateHistoryEntry_exactlyItsFields() {
        // setup

        // execution
        Map<String, String> entry = fields("DeviceOsUpdateHistoryEntry");

        // verifications
        assertThat(entry).containsExactlyInAnyOrderEntriesOf(Map.of(
                "identifier", "String!",
                "title", "String",
                "installedAt", "Instant!",
                "operation", "OsUpdateOperation",
                "result", "OsUpdateInstallResult",
                "errorCode", "String"));
    }

    @Test
    void osUpdatePolicy_exactlyItsFieldsAndTheFieldsOfItsInput() {
        // setup
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("id", "ID!");
        expected.put("name", "String!");
        expected.put("enabled", "Boolean!");
        expected.put("restartDeadlineSeconds", "Long");
        expected.put("restartCountdownSeconds", "Int");
        expected.put("installWindow", "OsUpdateInstallWindow");
        expected.put("daysAfterRelease", "Int!");
        expected.put("incidentSettings", "OsUpdateIncidentSettings!");
        expected.put("machineIds", "[String!]!");
        expected.put("organizationIds", "[String!]!");
        expected.put("osProductType", "OsProductType");
        expected.put("deviceCount", "Int!");
        expected.put("assignedDevices", "DeviceConnection!");
        expected.put("assignedDeviceFilters", "DeviceFilters!");
        expected.put("createdAt", "Instant!");
        expected.put("updatedAt", "Instant!");
        Map<String, String> expectedInput = new LinkedHashMap<>();
        expectedInput.put("name", "String!");
        expectedInput.put("enabled", "Boolean!");
        expectedInput.put("restartDeadlineSeconds", "Long");
        expectedInput.put("restartCountdownSeconds", "Int");
        expectedInput.put("installWindow", "OsUpdateInstallWindowInput");
        expectedInput.put("daysAfterRelease", "Int!");
        expectedInput.put("incidentSettings", "OsUpdateIncidentSettingsInput");
        expectedInput.put("machineIds", "[String!]");
        expectedInput.put("moveDevices", "Boolean!");
        expectedInput.put("organizationIds", "[String!]");
        expectedInput.put("osProductType", "OsProductType");
        Map<String, String> expectedWindow = Map.of(
                "daysOfWeek", "[DayOfWeek!]!", "fromTime", "String!", "toTime", "String!");
        Map<String, String> expectedIncidentSettings = Map.of(
                "createIncident", "Boolean!", "severity", "OsUpdateIncidentSeverity", "createTicket", "Boolean!",
                "ticketStatusId", "ID", "ticketAssigneeId", "ID");

        // execution, verifications
        assertThat(fields("OsUpdatePolicy")).containsExactlyInAnyOrderEntriesOf(expected);
        assertThat(inputFields("OsUpdatePolicyInput")).containsExactlyInAnyOrderEntriesOf(expectedInput);
        assertThat(fields("OsUpdateInstallWindow")).containsExactlyInAnyOrderEntriesOf(expectedWindow);
        assertThat(inputFields("OsUpdateInstallWindowInput")).containsExactlyInAnyOrderEntriesOf(expectedWindow);
        assertThat(fields("OsUpdateIncidentSettings")).containsExactlyInAnyOrderEntriesOf(expectedIncidentSettings);
        assertThat(inputFields("OsUpdateIncidentSettingsInput"))
                .containsExactlyInAnyOrderEntriesOf(expectedIncidentSettings);
    }

    @Test
    void osUpdatePolicyDeviceLists_filteredPagedSearchedAndSortedAsTheAssignedDevicesOfASoftwareBundle() {
        // setup
        ObjectTypeDefinition softwareBundleType =
                schema.getType("SoftwareBundle", ObjectTypeDefinition.class).orElseThrow();
        ObjectTypeDefinition osUpdatePolicyType =
                schema.getType("OsUpdatePolicy", ObjectTypeDefinition.class).orElseThrow();
        FieldDefinition bundleAssignedDevices = field(softwareBundleType, "assignedDevices").orElseThrow();
        FieldDefinition bundleAssignedDeviceFilters = field(softwareBundleType, "assignedDeviceFilters").orElseThrow();
        Map<String, String> bundleAssignedDevicesArguments = arguments(bundleAssignedDevices);
        Map<String, String> bundleAssignedDeviceFiltersArguments = arguments(bundleAssignedDeviceFilters);

        // execution
        FieldDefinition assignedDevices = field(osUpdatePolicyType, "assignedDevices").orElseThrow();
        FieldDefinition assignedDeviceFilters = field(osUpdatePolicyType, "assignedDeviceFilters").orElseThrow();

        // verifications
        assertThat(arguments(assignedDevices)).containsExactlyInAnyOrderEntriesOf(bundleAssignedDevicesArguments);
        assertThat(arguments(assignedDeviceFilters))
                .containsExactlyInAnyOrderEntriesOf(bundleAssignedDeviceFiltersArguments);
    }

    @Test
    void osUpdatePolicyMutations_addAllDevicesIsAnOptionalArgumentBesideTheInput() {
        // setup
        Map<String, String> expectedCreateArguments = Map.of(
                "input", "OsUpdatePolicyInput!", "allAssignableDevices", "OsUpdatePolicyAllAssignableDevicesInput");
        Map<String, String> expectedUpdateArguments = Map.of("id", "ID!",
                "input", "OsUpdatePolicyInput!", "allAssignableDevices", "OsUpdatePolicyAllAssignableDevicesInput");

        // execution
        FieldDefinition createOsUpdatePolicy = mutationField("createOsUpdatePolicy").orElseThrow();
        FieldDefinition updateOsUpdatePolicy = mutationField("updateOsUpdatePolicy").orElseThrow();

        // verifications
        assertThat(arguments(createOsUpdatePolicy)).containsExactlyInAnyOrderEntriesOf(expectedCreateArguments);
        assertThat(arguments(updateOsUpdatePolicy)).containsExactlyInAnyOrderEntriesOf(expectedUpdateArguments);
    }

    @Test
    void osUpdatePolicyDeviceMutations_takeTheIdAndTheDevicesAndReturnThePolicy() {
        // setup
        Map<String, String> expectedAddArguments =
                Map.of("id", "ID!", "machineIds", "[String!]!", "moveDevices", "Boolean!");
        Map<String, String> expectedRemoveArguments = Map.of("id", "ID!", "machineIds", "[String!]!");

        // execution
        FieldDefinition addDevices = mutationField("addDevicesToOsUpdatePolicy").orElseThrow();
        FieldDefinition removeDevices = mutationField("removeDevicesFromOsUpdatePolicy").orElseThrow();

        // verifications
        assertThat(arguments(addDevices)).containsExactlyInAnyOrderEntriesOf(expectedAddArguments);
        assertThat(print(addDevices.getType())).isEqualTo("OsUpdatePolicy!");
        assertThat(arguments(removeDevices)).containsExactlyInAnyOrderEntriesOf(expectedRemoveArguments);
        assertThat(print(removeDevices.getType())).isEqualTo("OsUpdatePolicy!");
    }

    @Test
    void osUpdatePolicyAllAssignableDevicesInput_theFilterAndSearchOfTheAssignableDevices() {
        // setup
        Map<String, String> expectedFields = Map.of("filter", "DeviceFilterInput", "search", "String");

        // execution
        Map<String, String> allAssignableDevicesFields = inputFields("OsUpdatePolicyAllAssignableDevicesInput");

        // verifications
        assertThat(allAssignableDevicesFields).containsExactlyInAnyOrderEntriesOf(expectedFields);
    }

    @Test
    void osUpdatePolicyAssignableDeviceFilters_optionsOfTheSameFilterAndSearchAsTheAssignableDevices() {
        // setup
        Map<String, String> expectedArguments = Map.of("filter", "DeviceFilterInput", "search", "String",
                "withDevicesOfOtherPolicies", "Boolean!", "policyId", "ID");

        // execution
        FieldDefinition query = queryField("osUpdatePolicyAssignableDeviceFilters").orElseThrow();

        // verifications
        assertThat(arguments(query)).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(query.getType())).isEqualTo("DeviceFilters!");
    }

    @Test
    void osUpdatePolicyAssignableDevices_filteredPagedSearchedAndSortedAsDevices() {
        // setup
        Map<String, String> expectedDevicesArguments = Map.of("filter", "DeviceFilterInput", "first", "Int",
                "after", "String", "last", "Int", "before", "String", "search", "String", "sort", "SortInput");
        Map<String, String> expectedArguments = new HashMap<>(expectedDevicesArguments);
        expectedArguments.put("withDevicesOfOtherPolicies", "Boolean!");
        expectedArguments.put("policyId", "ID");

        // execution
        Optional<FieldDefinition> query = queryField("osUpdatePolicyAssignableDevices");

        // verifications
        assertThat(query).as("Query.osUpdatePolicyAssignableDevices").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(query.get().getType())).isEqualTo("DeviceConnection!");
        Optional<FieldDefinition> devices = queryField("devices");
        assertThat(devices).as("Query.devices").isPresent();
        assertThat(print(devices.get().getType())).isEqualTo("DeviceConnection!");
        FieldDefinition devicesQuery = devices.orElseThrow();
        Map<String, String> devicesArguments = arguments(devicesQuery);
        assertThat(devicesArguments).containsExactlyInAnyOrderEntriesOf(expectedDevicesArguments);
    }

    @Test
    void osUpdateSettings_rootQueryWithoutArguments_theSettingsOfTheTenantWithTheSwitchOfNewDevices() {
        // setup
        Map<String, String> noArguments = Map.of();
        Map<String, String> expectedSettingsFields = Map.of("addNewDevicesAutomatically", "Boolean!",
                "incidentDefaults", "OsUpdateIncidentSettings!");

        // execution
        Optional<FieldDefinition> query = queryField("osUpdateSettings");

        // verifications
        assertThat(query).as("Query.osUpdateSettings").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(noArguments);
        assertThat(print(query.get().getType())).isEqualTo("OsUpdateSettings!");
        assertThat(fields("OsUpdateSettings")).containsExactlyInAnyOrderEntriesOf(expectedSettingsFields);
    }

    @Test
    void updateOsUpdateSettings_takesTheSettingsInputWithAnOptionalSwitchAndReturnsTheSettings() {
        // setup
        Map<String, String> expectedArguments = Map.of("input", "OsUpdateSettingsInput!");
        Map<String, String> expectedInputFields = Map.of("addNewDevicesAutomatically", "Boolean",
                "incidentDefaults", "OsUpdateIncidentSettingsInput");

        // execution
        Optional<FieldDefinition> mutation = mutationField("updateOsUpdateSettings");

        // verifications
        assertThat(mutation).as("Mutation.updateOsUpdateSettings").isPresent();
        assertThat(arguments(mutation.get())).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(mutation.get().getType())).isEqualTo("OsUpdateSettings!");
        assertThat(inputFields("OsUpdateSettingsInput")).containsExactlyInAnyOrderEntriesOf(expectedInputFields);
    }

    @Test
    void osUpdatePolicyTurnOnPreview_organizationsOptional_theTargetsAndTheNumbersOfLeftOutDevicesWithoutDevices() {
        // setup
        Map<String, String> expectedArguments = Map.of("organizationIds", "[String!]");
        Map<String, String> expectedPreviewFields = Map.of(
                "targets", "[OsUpdatePolicyTurnOnTarget!]!",
                "notManageableDeviceCount", "Int!",
                "notManageableDevices", "[OsUpdateNotManageableDevice!]!",
                "productTypeNotReportedDeviceCount", "Int!");
        Map<String, String> expectedNotManageableDeviceFields = Map.of(
                "machineId", "String!",
                "reasons", "[String!]!",
                "machine", "Machine");
        Map<String, String> expectedTargetFields = Map.of(
                "osUpdatePolicy", "OsUpdatePolicy",
                "newPolicy", "OsUpdateNewPolicy",
                "addedDeviceCount", "Int!",
                "addedDevices", "DeviceConnection!");

        // execution
        Optional<FieldDefinition> query = queryField("osUpdatePolicyTurnOnPreview");

        // verifications
        assertThat(query).as("Query.osUpdatePolicyTurnOnPreview").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(query.get().getType())).isEqualTo("OsUpdatePolicyTurnOnPreview!");
        assertThat(fields("OsUpdatePolicyTurnOnPreview")).containsExactlyInAnyOrderEntriesOf(expectedPreviewFields);
        assertThat(fields("OsUpdatePolicyTurnOnTarget")).containsExactlyInAnyOrderEntriesOf(expectedTargetFields);
        ObjectTypeDefinition target = schema.getType("OsUpdatePolicyTurnOnTarget", ObjectTypeDefinition.class).get();
        assertThat(arguments(field(target, "addedDevices").get()))
                .containsExactlyInAnyOrderEntriesOf(Map.of("first", "Int", "after", "String"));
        assertThat(fields("OsUpdateNotManageableDevice"))
                .containsExactlyInAnyOrderEntriesOf(expectedNotManageableDeviceFields);
        assertThat(schema.getType("OsUpdatePolicyTurnOnLeftOutDevice")).isEmpty();
        assertThat(schema.getType("OsUpdatePolicyTurnOnLeftOutReason")).isEmpty();
    }

    @Test
    void turnOnOsUpdatePolicies_organizationsOptional_thePoliciesTheDevicesJoined() {
        // setup
        Map<String, String> expectedArguments = Map.of("organizationIds", "[String!]");

        // execution
        Optional<FieldDefinition> mutation = mutationField("turnOnOsUpdatePolicies");

        // verifications
        assertThat(mutation).as("Mutation.turnOnOsUpdatePolicies").isPresent();
        assertThat(arguments(mutation.get())).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(mutation.get().getType())).isEqualTo("[OsUpdatePolicy!]!");
    }

    @Test
    void osUpdateNewPolicy_theSettingsOrganizationsAndProductTypeOfAPolicyWithoutItsIdDevicesAndDates() {
        // setup
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("name", "String!");
        expected.put("enabled", "Boolean!");
        expected.put("restartDeadlineSeconds", "Long");
        expected.put("restartCountdownSeconds", "Int");
        expected.put("installWindow", "OsUpdateInstallWindow");
        expected.put("daysAfterRelease", "Int!");
        expected.put("incidentSettings", "OsUpdateIncidentSettings!");
        expected.put("organizationIds", "[String!]!");
        expected.put("osProductType", "OsProductType");

        // execution
        Map<String, String> newPolicyFields = fields("OsUpdateNewPolicy");

        // verifications
        assertThat(newPolicyFields).containsExactlyInAnyOrderEntriesOf(expected);
    }

    @Test
    void stabilityTypes_exactlyTheFieldsTheTablesShow() {
        // setup
        Map<String, String> expectedTenantStability = Map.of(
                "ratedDeviceCount", "Int!",
                "collectingDeviceCount", "Int!",
                "medianScore", "Float",
                "worseDeviceCount", "Int!",
                "blueScreenDeviceCount", "Int!",
                "expectedBlueScreenDeviceCount", "Float!",
                "problem", "Boolean!",
                "installedTogether", "[OsUpdateInstalledTogether!]!");
        Map<String, String> expectedInstalledTogether = Map.of(
                "identifier", "String!",
                "title", "String",
                "share", "Float!");
        Map<String, String> expectedStability = Map.ofEntries(
                Map.entry("installedAt", "Instant!"),
                Map.entry("installedTogether", "[String!]!"),
                Map.entry("bootedAt", "Instant"),
                Map.entry("status", "OsUpdateStabilityStatus!"),
                Map.entry("score", "Float"),
                Map.entry("reasons", "[OsUpdateStabilityReason!]!"),
                Map.entry("onlineHours", "Int!"),
                Map.entry("closesAt", "Instant"),
                Map.entry("windowsIndexBefore", "Float"),
                Map.entry("windowsIndexAfter", "Float"));
        Map<String, String> expectedReason = Map.of(
                "type", "OsUpdateStabilityReasonType!",
                "afterInstall", "Int",
                "expected", "Float",
                "firstDay", "Int",
                "penalty", "Float!",
                "programs", "[String!]!");

        // execution
        Map<String, String> tenantStability = fields("OsUpdateTenantStability");
        Map<String, String> installedTogether = fields("OsUpdateInstalledTogether");
        Map<String, String> stability = fields("OsUpdateStability");
        Map<String, String> reason = fields("OsUpdateStabilityReason");

        // verifications
        assertThat(tenantStability).containsExactlyInAnyOrderEntriesOf(expectedTenantStability);
        assertThat(installedTogether).containsExactlyInAnyOrderEntriesOf(expectedInstalledTogether);
        assertThat(stability).containsExactlyInAnyOrderEntriesOf(expectedStability);
        assertThat(reason).containsExactlyInAnyOrderEntriesOf(expectedReason);
    }

    @Test
    void deviceFilterInput_nothingOfOsUpdatePolicies() {
        // execution
        Map<String, String> deviceFilterFields = inputFields("DeviceFilterInput");

        // verifications
        assertThat(deviceFilterFields.keySet()).noneMatch(field -> field.toLowerCase().contains("osupdate"));
    }

    @ParameterizedTest
    @MethodSource("enumsOfTheFeature")
    void enum_sameValuesInTheSameOrderAsTheStoredOne(String graphQlName, Class<? extends Enum<?>> storedEnum) {
        // setup
        List<String> storedValues = Arrays.stream(storedEnum.getEnumConstants()).map(Enum::name).toList();

        // execution
        List<String> schemaValues = enumValues(graphQlName);

        // verifications
        assertThat(schemaValues).containsExactlyElementsOf(storedValues);
    }

    private static Stream<Arguments> enumsOfTheFeature() {
        return Stream.of(
                Arguments.of("OsPlatform", OsPlatform.class),
                Arguments.of("OsUpdateScanState", OsUpdateScanState.class),
                Arguments.of("OsUpdateListConfidence", OsUpdateListConfidence.class),
                Arguments.of("OsPatchState", OsPatchState.class),
                Arguments.of("OsProductType", OsProductType.class),
                Arguments.of("OsRebootPending", OsRebootPending.class),
                Arguments.of(
                        "OsUpdateManageabilityState", OsUpdateManageabilityState.class),
                Arguments.of("OsUpdateAuthorization", OsUpdateAuthorization.class),
                Arguments.of("OsUpdateSeverity", OsUpdateSeverity.class),
                Arguments.of("OsUpdateSeverityFilter", OsUpdateSeverityFilter.class),
                Arguments.of("OsUpdateRebootBehavior", OsUpdateRebootBehavior.class),
                Arguments.of("MacosUpdatePresence", MacosUpdatePresence.class),
                Arguments.of("OsUpdateOperation", OsUpdateOperation.class),
                Arguments.of("OsUpdateInstallResult", OsUpdateInstallResult.class),
                Arguments.of("OsUpdateStabilityStatus", OsUpdateStabilityStatus.class),
                Arguments.of("OsUpdateStabilityReasonType", OsUpdateStabilityReasonType.class),
                Arguments.of("OsUpdateType", OsUpdateType.class),
                Arguments.of("OsUpdateClassification", OsUpdateClassification.class),
                Arguments.of("OsUpdateOnDeviceStatus", OsUpdateOnDeviceStatus.class),
                Arguments.of("DayOfWeek", DayOfWeek.class),
                Arguments.of("OsUpdateIncidentSeverity", OsUpdateIncidentSeverity.class));
    }

    private static Map<String, String> fields(String typeName) {
        Optional<ObjectTypeDefinition> type = schema.getType(typeName, ObjectTypeDefinition.class);
        assertThat(type).as("type %s in schema/*.graphqls", typeName).isPresent();
        Map<String, String> fields = new LinkedHashMap<>();
        for (FieldDefinition field : type.get().getFieldDefinitions()) {
            fields.put(field.getName(), print(field.getType()));
        }
        return fields;
    }

    private static Map<String, String> inputFields(String typeName) {
        Optional<InputObjectTypeDefinition> type = schema.getType(typeName, InputObjectTypeDefinition.class);
        assertThat(type).as("input %s in schema/*.graphqls", typeName).isPresent();
        Map<String, String> fields = new LinkedHashMap<>();
        for (InputValueDefinition field : type.get().getInputValueDefinitions()) {
            fields.put(field.getName(), print(field.getType()));
        }
        return fields;
    }

    private static List<String> enumValues(String typeName) {
        Optional<EnumTypeDefinition> type = schema.getType(typeName, EnumTypeDefinition.class);
        assertThat(type).as("enum %s in schema/*.graphqls", typeName).isPresent();
        return type.get().getEnumValueDefinitions().stream().map(EnumValueDefinition::getName).toList();
    }

    private static Optional<FieldDefinition> queryField(String name) {
        Stream<FieldDefinition> declared = schema.getType("Query", ObjectTypeDefinition.class).stream()
                .flatMap(query -> query.getFieldDefinitions().stream());
        Stream<FieldDefinition> extended = schema.objectTypeExtensions().getOrDefault("Query", List.of()).stream()
                .map(ObjectTypeExtensionDefinition::getFieldDefinitions)
                .flatMap(List::stream);
        return Stream.concat(declared, extended).filter(field -> field.getName().equals(name)).findFirst();
    }

    private static Optional<FieldDefinition> mutationField(String name) {
        Stream<FieldDefinition> declared = schema.getType("Mutation", ObjectTypeDefinition.class).stream()
                .flatMap(mutation -> mutation.getFieldDefinitions().stream());
        Stream<FieldDefinition> extended = schema.objectTypeExtensions().getOrDefault("Mutation", List.of()).stream()
                .map(ObjectTypeExtensionDefinition::getFieldDefinitions)
                .flatMap(List::stream);
        return Stream.concat(declared, extended).filter(field -> field.getName().equals(name)).findFirst();
    }

    private static Optional<FieldDefinition> extensionField(String typeName, String name) {
        return schema.objectTypeExtensions().getOrDefault(typeName, List.of()).stream()
                .map(ObjectTypeExtensionDefinition::getFieldDefinitions)
                .flatMap(List::stream)
                .filter(field -> field.getName().equals(name))
                .findFirst();
    }

    private static Optional<FieldDefinition> field(ObjectTypeDefinition type, String name) {
        return type.getFieldDefinitions().stream().filter(field -> field.getName().equals(name)).findFirst();
    }

    private static Map<String, String> arguments(FieldDefinition field) {
        Map<String, String> arguments = new LinkedHashMap<>();
        for (InputValueDefinition argument : field.getInputValueDefinitions()) {
            arguments.put(argument.getName(), print(argument.getType()));
        }
        return arguments;
    }

    private static String print(Type<?> type) {
        return AstPrinter.printAst(type);
    }
}
