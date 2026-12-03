package com.openframe.api.schema;

import com.openframe.api.dto.rmm.osupdate.OsUpdateSeverityFilter;
import com.openframe.data.document.rmm.osupdate.MacosUpdatePresence;
import com.openframe.data.document.rmm.osupdate.OsPatchState;
import com.openframe.data.document.rmm.osupdate.OsPlatform;
import com.openframe.data.document.rmm.osupdate.OsRebootPending;
import com.openframe.data.document.rmm.osupdate.OsUpdateAuthorization;
import com.openframe.data.document.rmm.osupdate.OsUpdateClassification;
import com.openframe.data.document.rmm.osupdate.OsUpdateDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSeverity;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallResult;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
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
                "statuses", "[OsUpdateDeviceStatus!]", "organizationIds", "[String!]"));
        assertThat(print(query.get().getType())).isEqualTo("OsUpdateDeviceConnection!");
        assertThat(fields("OsUpdateDeviceConnection")).containsExactlyInAnyOrderEntriesOf(
                Map.of("edges", "[OsUpdateDeviceEdge!]!", "pageInfo", "PageInfo!"));
        assertThat(fields("OsUpdateDeviceEdge")).containsExactlyInAnyOrderEntriesOf(
                Map.of("node", "OsUpdateDevice!", "cursor", "String!"));
        assertThat(fields("OsUpdateDevice")).containsExactlyInAnyOrderEntriesOf(Map.of(
                "machineId", "String!",
                "status", "OsUpdateDeviceStatus!",
                "pendingSince", "Instant",
                "installedAt", "Instant",
                "lastInstallFailedAt", "Instant",
                "lastInstallErrorCode", "String",
                "lastScanAt", "Instant",
                "machine", "Machine"));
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
        expected.put("enrichedAt", "Instant");
        expected.put("firstSeenAt", "Instant!");
        expected.put("pendingDeviceCount", "Int!");
        expected.put("installedDeviceCount", "Int!");
        expected.put("failedDeviceCount", "Int!");

        // execution
        Map<String, String> osUpdate = fields("OsUpdate");

        // verifications
        assertThat(osUpdate).containsExactlyInAnyOrderEntriesOf(expected);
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

    @ParameterizedTest
    @ValueSource(strings = {"deviceOsUpdates", "deviceOsReport"})
    void queriesOfTheEarlierDesign_notInTheSchema(String name) {
        // setup

        // execution
        Optional<FieldDefinition> query = queryField(name);

        // verifications
        assertThat(query).as("Query.%s", name).isEmpty();
    }

    @Test
    void deviceOsState_exactlyTheFieldsOfTheOsTab() {
        // setup
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("platform", "OsPlatform");
        expected.put("osVersion", "String");
        expected.put("osBuild", "String");
        expected.put("osProductName", "String");
        expected.put("scanState", "OsUpdateScanState");
        expected.put("lastScanAt", "Instant");
        expected.put("pendingUpdatesConfidence", "OsUpdateListConfidence");
        expected.put("patchState", "OsPatchState");
        expected.put("rebootPending", "OsRebootPending");
        expected.put("rebootPendingSince", "Instant");
        expected.put("manageability", "OsUpdateManageability");
        expected.put("osUpdateAuthorization", "OsUpdateAuthorization");
        expected.put("lastOsInstall", "LastOsInstall");
        expected.put("reportedAt", "Instant");
        expected.put("receivedAt", "Instant!");

        // execution
        Map<String, String> osState = fields("DeviceOsState");

        // verifications
        assertThat(osState).containsExactlyInAnyOrderEntriesOf(expected);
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
        expected.put("incidentSettings", "OsUpdateIncidentSettings!");
        expected.put("machineIds", "[String!]!");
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
        expectedInput.put("incidentSettings", "OsUpdateIncidentSettingsInput");
        expectedInput.put("machineIds", "[String!]!");
        expectedInput.put("allAssignableDevices", "OsUpdatePolicyAllAssignableDevicesInput");
        Map<String, String> expectedIncidentSettings = Map.of(
                "createIncident", "Boolean!", "severity", "OsUpdateIncidentSeverity", "createTicket", "Boolean!");

        // execution, verifications
        assertThat(fields("OsUpdatePolicy")).containsExactlyInAnyOrderEntriesOf(expected);
        assertThat(inputFields("OsUpdatePolicyInput")).containsExactlyInAnyOrderEntriesOf(expectedInput);
        assertThat(fields("OsUpdateIncidentSettings")).containsExactlyInAnyOrderEntriesOf(expectedIncidentSettings);
        assertThat(inputFields("OsUpdateIncidentSettingsInput"))
                .containsExactlyInAnyOrderEntriesOf(expectedIncidentSettings);
    }

    @Test
    void osUpdatePolicyDeviceLists_filteredPagedSearchedAndSortedAsTheAssignedDevicesOfASoftwareBundle() {
        // setup
        Optional<ObjectTypeDefinition> softwareBundle = schema.getType("SoftwareBundle", ObjectTypeDefinition.class);
        Optional<ObjectTypeDefinition> osUpdatePolicy = schema.getType("OsUpdatePolicy", ObjectTypeDefinition.class);
        assertThat(softwareBundle).as("type SoftwareBundle").isPresent();
        assertThat(osUpdatePolicy).as("type OsUpdatePolicy").isPresent();

        // execution
        Optional<FieldDefinition> assignedDevices = field(osUpdatePolicy.get(), "assignedDevices");
        Optional<FieldDefinition> assignedDeviceFilters = field(osUpdatePolicy.get(), "assignedDeviceFilters");

        // verifications
        Optional<FieldDefinition> bundleAssignedDevices = field(softwareBundle.get(), "assignedDevices");
        Optional<FieldDefinition> bundleAssignedDeviceFilters = field(softwareBundle.get(), "assignedDeviceFilters");
        assertThat(assignedDevices).as("OsUpdatePolicy.assignedDevices").isPresent();
        assertThat(assignedDeviceFilters).as("OsUpdatePolicy.assignedDeviceFilters").isPresent();
        assertThat(bundleAssignedDevices).as("SoftwareBundle.assignedDevices").isPresent();
        assertThat(bundleAssignedDeviceFilters).as("SoftwareBundle.assignedDeviceFilters").isPresent();
        assertThat(arguments(assignedDevices.get()))
                .containsExactlyInAnyOrderEntriesOf(arguments(bundleAssignedDevices.get()));
        assertThat(arguments(assignedDeviceFilters.get()))
                .containsExactlyInAnyOrderEntriesOf(arguments(bundleAssignedDeviceFilters.get()));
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
        Map<String, String> expectedArguments = Map.of("filter", "DeviceFilterInput", "search", "String");

        // execution
        Optional<FieldDefinition> query = queryField("osUpdatePolicyAssignableDeviceFilters");

        // verifications
        assertThat(query).as("Query.osUpdatePolicyAssignableDeviceFilters").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(query.get().getType())).isEqualTo("DeviceFilters!");
    }

    @Test
    void osUpdatePolicyAssignableDevices_filteredPagedSearchedAndSortedAsDevices() {
        // setup
        Map<String, String> expectedArguments = Map.of("filter", "DeviceFilterInput", "first", "Int",
                "after", "String", "last", "Int", "before", "String", "search", "String", "sort", "SortInput");

        // execution
        Optional<FieldDefinition> query = queryField("osUpdatePolicyAssignableDevices");

        // verifications
        assertThat(query).as("Query.osUpdatePolicyAssignableDevices").isPresent();
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(expectedArguments);
        assertThat(print(query.get().getType())).isEqualTo("DeviceConnection!");
        Optional<FieldDefinition> devices = queryField("devices");
        assertThat(devices).as("Query.devices").isPresent();
        assertThat(print(devices.get().getType())).isEqualTo("DeviceConnection!");
        assertThat(arguments(query.get())).containsExactlyInAnyOrderEntriesOf(arguments(devices.get()));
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
                Arguments.of("OsUpdateType", OsUpdateType.class),
                Arguments.of("OsUpdateClassification", OsUpdateClassification.class),
                Arguments.of("OsUpdateDeviceStatus", OsUpdateDeviceStatus.class),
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
