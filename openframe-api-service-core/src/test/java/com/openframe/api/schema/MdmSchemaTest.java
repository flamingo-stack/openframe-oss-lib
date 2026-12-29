package com.openframe.api.schema;

import com.openframe.api.dto.device.mdm.DeviceMdmResponse;
import com.openframe.api.dto.device.mdm.MdmEnrollmentState;
import com.openframe.api.dto.device.mdm.MdmPlatform;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.Profile;
import com.openframe.api.service.mdm.WindowsMdmProfileViewMapperImpl;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.document.device.mdm.MdmProfileSeverity;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import graphql.GraphQL;
import graphql.language.BooleanValue;
import graphql.language.StringValue;
import graphql.schema.Coercing;
import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLEnumValueDefinition;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLInputObjectType;
import graphql.schema.GraphQLList;
import graphql.schema.GraphQLNonNull;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLScalarType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLType;
import graphql.schema.GraphQLTypeUtil;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MdmSchemaTest {

    private static final String PROFILE_XML = """
            <Add>
                <Item><Target><LocURI> ./Device/Camera </LocURI></Target><Data>0</Data></Item>
                <Item><Target><LocURI>./Device/Vendor/MSFT/Policy/Config/Update/AllowAutoUpdate</LocURI></Target><Data>1</Data></Item>
            </Add>
            <Replace><Item><Target><LocURI>./Device/Camera</LocURI></Target><Data>1</Data></Item></Replace>
            """;

    private static final String SHARED_TYPES = """
            type Query { machine: Machine }
            type Mutation { _placeholder: Boolean }
            scalar Instant
            type PageInfo {
                hasNextPage: Boolean!
                hasPreviousPage: Boolean!
                startCursor: String
                endCursor: String
            }
            enum OsType {
                WINDOWS
                MAC_OS
            }
            type Organization { organizationId: String! }
            type User { id: ID! }
            type Machine {
                machineId: String!
                osType: OsType!
            }
            type DeviceFilterOption {
                value: String!
                label: String!
                count: Int!
            }
            type DeviceFilters { filteredCount: Int! }
            input DeviceFilterInput { osTypes: [String!] }
            type MutationError {
                field: [String!]
                message: String!
            }
            type MutationDeletePayload {
                deletedId: ID
                userErrors: [MutationError!]!
            }
            input MutationDeleteInput { id: ID! }
            """;

    private static GraphQLSchema schema;

    @BeforeAll
    static void buildSchema() throws Exception {
        TypeDefinitionRegistry registry = new SchemaParser().parse(SHARED_TYPES);
        registry.merge(new SchemaParser().parse(read("schema/mdm.graphqls")));

        RuntimeWiring wiring = RuntimeWiring.newRuntimeWiring()
                .scalar(passThroughScalar("Instant"))
                .type("Query", query -> query
                        .dataFetcher("machine", environment -> Map.of("mdm", DeviceMdmResponse.builder()
                                .state(MdmEnrollmentState.UNENROLLED)
                                .platform(MdmPlatform.WINDOWS)
                                .actions(List.of())
                                .build()))
                        .dataFetcher("mdmProfileIncidentDefaults", environment ->
                                new MdmProfileIncidentRule(true, MdmProfileSeverity.HIGH, true, null, null))
                        .dataFetcher("mdmProfile", environment -> profileWithSavedXml()))
                .build();
        schema = new SchemaGenerator().makeExecutableSchema(registry, wiring);
    }

    @Test
    void deviceMdmResolvesTheActionsListFromTheWindowsProjection() {
        var result = GraphQL.newGraphQL(schema).build().execute("{ machine { mdm { actions { available } } } }");

        assertThat(result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        assertThat(data).containsEntry("machine", Map.of("mdm", Map.of("actions", List.of())));
    }

    @Test
    void profileLocationsComeFromSavedXmlInGraphQlAndMingoJson() {
        List<String> expected = List.of("./Device/Camera",
                "./Device/Vendor/MSFT/Policy/Config/Update/AllowAutoUpdate", "./Device/Camera");
        var result = GraphQL.newGraphQL(schema).build().execute("{ mdmProfile(id: \"w-profile\") { locUris } }");

        assertThat(result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        assertThat(data).containsEntry("mdmProfile", Map.of("locUris", expected));
        var mapper = JsonMapper.builder().build();
        assertThat(mapper.valueToTree(profileWithSavedXml()).path("locUris")).isEqualTo(mapper.valueToTree(expected));
    }

    private static Profile profileWithSavedXml() {
        WindowsMdmProfile profile = WindowsMdmProfile.builder().id("w-profile").payload(PROFILE_XML).build();
        return new WindowsMdmProfileViewMapperImpl().toProfile(profile, Map.of());
    }

    @Test
    void resolvesTheExistingIncidentRuleFields() {
        var result = GraphQL.newGraphQL(schema).build()
                .execute("{ mdmProfileIncidentDefaults { createIncident severity createTicket } }");

        assertThat(result.getErrors()).isEmpty();
        Map<String, Object> data = result.getData();
        assertThat(data).containsEntry("mdmProfileIncidentDefaults",
                Map.of("createIncident", true, "severity", "HIGH", "createTicket", true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"IOS", "IPADOS", "ANDROID"})
    void osType_hasNoPhonesOrTablets(String value) {
        // setup
        GraphQLEnumType osType = schema.getTypeAs("OsType");

        // execution
        GraphQLEnumValueDefinition definition = osType.getValue(value);

        // verifications
        assertThat(definition).isNull();
    }

    @Test
    void customerEnrollmentCountIsAvailableToTheProfilePicker() {
        // setup
        GraphQLObjectType organization = schema.getObjectType("Organization");

        // execution
        GraphQLFieldDefinition count = organization.getFieldDefinition("windowsMdmEnrolledDeviceCount");

        // verifications
        assertThat(count).isNotNull();
        assertThat(GraphQLTypeUtil.simplePrint(count.getType())).isEqualTo("Int");
    }

    @Test
    void machineMdm_nullForDevicesMdmNeverManaged() {
        // setup
        GraphQLFieldDefinition mdm = schema.getObjectType("Machine").getFieldDefinition("mdm");

        // execution
        GraphQLType type = mdm.getType();

        // verifications
        assertThat(type).isNotInstanceOf(GraphQLNonNull.class);
        assertThat(GraphQLTypeUtil.simplePrint(type)).isEqualTo("DeviceMdm");
    }

    @Test
    void mdmPlatforms_nonNullList() {
        // setup
        GraphQLFieldDefinition query = schema.getQueryType().getFieldDefinition("mdmPlatforms");

        // execution
        GraphQLType type = GraphQLTypeUtil.unwrapNonNull(query.getType());

        // verifications
        assertThat(query.getType()).isInstanceOf(GraphQLNonNull.class);
        assertThat(type).isInstanceOf(GraphQLList.class);
    }

    @Test
    void mdmPlatforms_windowsStatusWithoutPushCertificateExpiry() {
        // setup
        GraphQLFieldDefinition query = schema.getQueryType().getFieldDefinition("mdmPlatforms");
        GraphQLObjectType status = schema.getObjectType("MdmPlatformStatus");

        // execution
        String type = GraphQLTypeUtil.simplePrint(query.getType());
        List<String> fields = status.getFieldDefinitions().stream().map(GraphQLFieldDefinition::getName).toList();

        // verifications
        assertThat(type).isEqualTo("[MdmPlatformStatus!]!");
        assertThat(fields).containsExactlyInAnyOrder("platform", "connected", "enrolledDevices");
    }

    @Test
    void mdmPlatform_windowsAndMac() {
        // setup
        GraphQLEnumType platform = schema.getTypeAs("MdmPlatform");

        // execution
        List<String> values = platform.getValues().stream().map(GraphQLEnumValueDefinition::getName).toList();

        // verifications
        assertThat(values).containsExactly("WINDOWS", "MAC_OS");
        assertThat(schema.getObjectType("MdmPlatformStatus").getFieldDefinition("expiresAt")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"mdmEnrollmentLinks", "mdmCommands", "mdmCustomCommands"})
    void query_hasNoPhoneAndTabletContracts(String field) {
        // execution
        GraphQLFieldDefinition definition = schema.getQueryType().getFieldDefinition(field);

        // verifications
        assertThat(definition).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"createMdmEnrollmentLink", "renewMdmEnrollmentLink", "revokeMdmEnrollmentLink",
            "sendMdmEnrollmentLink", "runMdmCommand", "runMdmCustomCommand", "createMdmCustomCommand",
            "updateMdmCustomCommand", "deleteMdmCustomCommand"})
    void mutation_hasNoPhoneAndTabletContracts(String field) {
        // execution
        GraphQLFieldDefinition definition = schema.getMutationType().getFieldDefinition(field);

        // verifications
        assertThat(definition).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"method", "supervised", "enrollmentLinkId", "availableCommands"})
    void deviceMdm_hasNoPhoneAndTabletFields(String field) {
        // execution
        GraphQLFieldDefinition definition = schema.getObjectType("DeviceMdm").getFieldDefinition(field);

        // verifications
        assertThat(definition).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"MANAGED", "UNENROLLED", "PENDING", "NOT_SUPPORTED", "OTHER_MDM", "WIPED", "ENROLLMENT_FAILED"})
    void mdmEnrollmentState_coversWindowsStates(String value) {
        // setup
        GraphQLEnumType state = schema.getTypeAs("MdmEnrollmentState");

        // execution
        GraphQLEnumValueDefinition definition = state.getValue(value);

        // verifications
        assertThat(definition).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"removeDeviceFromMdm", "addDeviceToMdm"})
    void mutation_hasNoSeparateRemoveOrAddFromMdm(String field) {
        // execution
        GraphQLFieldDefinition definition = schema.getObjectType("Mutation").getFieldDefinition(field);

        // verifications
        assertThat(definition).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"removedAt", "removedBy", "removedByUser"})
    void deviceMdm_hasNoRemovalFields(String field) {
        // execution
        GraphQLFieldDefinition definition = schema.getObjectType("DeviceMdm").getFieldDefinition(field);

        // verifications
        assertThat(definition).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"NOT_IN_SCOPE"})
    void mdmEnrollmentState_hasNoOrganizationSwitch(String value) {
        // setup
        GraphQLEnumType state = schema.getTypeAs("MdmEnrollmentState");

        // execution
        GraphQLEnumValueDefinition definition = state.getValue(value);

        // verifications
        assertThat(definition).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ENROLLED", "PENDING", "NOT_SUPPORTED", "OTHER_MDM", "LOCK_PENDING", "LOCKED", "WIPE_PENDING", "WIPED", "ENROLLMENT_FAILED"})
    void mdmStatus_coversTheMdmColumn(String value) {
        // setup
        GraphQLEnumType status = schema.getTypeAs("MdmStatus");

        // execution
        GraphQLEnumValueDefinition definition = status.getValue(value);

        // verifications
        assertThat(definition).isNotNull();
    }

    @Test
    void deviceMdm_enrollmentErrorSaysWhyEnrollmentFailed() {
        // setup
        GraphQLObjectType deviceMdm = schema.getObjectType("DeviceMdm");

        // execution
        GraphQLType error = deviceMdm.getFieldDefinition("enrollmentError").getType();

        // verifications
        assertThat(GraphQLTypeUtil.simplePrint(error)).isEqualTo("String");
    }

    @Test
    void deviceMdm_windowsPartsNullableActionsNonNull() {
        // setup
        GraphQLObjectType deviceMdm = schema.getObjectType("DeviceMdm");

        // execution
        String actions = GraphQLTypeUtil.simplePrint(deviceMdm.getFieldDefinition("actions").getType());
        GraphQLType status = deviceMdm.getFieldDefinition("status").getType();
        GraphQLType diskEncryption = deviceMdm.getFieldDefinition("diskEncryption").getType();
        GraphQLType lock = deviceMdm.getFieldDefinition("lock").getType();
        GraphQLType wipe = deviceMdm.getFieldDefinition("wipe").getType();

        // verifications
        assertThat(actions).isEqualTo("[MdmDeviceActionAvailability!]!");
        assertThat(deviceMdm.getFieldDefinition("availableActions")).isNull();
        assertThat(status).isNotInstanceOf(GraphQLNonNull.class);
        assertThat(diskEncryption).isNotInstanceOf(GraphQLNonNull.class);
        assertThat(lock).isNotInstanceOf(GraphQLNonNull.class);
        assertThat(wipe).isNotInstanceOf(GraphQLNonNull.class);
    }

    @Test
    void mdmDeviceActionAvailability_carriesTheReasonAnActionCannotRun() {
        // setup
        GraphQLObjectType availability = schema.getObjectType("MdmDeviceActionAvailability");

        // execution
        String available = GraphQLTypeUtil.simplePrint(availability.getFieldDefinition("available").getType());
        String reason = GraphQLTypeUtil.simplePrint(availability.getFieldDefinition("unavailableReason").getType());

        // verifications
        assertThat(available).isEqualTo("Boolean!");
        assertThat(reason).isEqualTo("MdmActionUnavailableReason");
    }

    @Test
    void diskEncryption_neverCarriesTheRecoveryKey() {
        // setup
        GraphQLObjectType diskEncryption = schema.getObjectType("DiskEncryption");

        // execution
        GraphQLFieldDefinition key = diskEncryption.getFieldDefinition("key");
        GraphQLFieldDefinition stored = diskEncryption.getFieldDefinition("recoveryKeyStored");

        // verifications
        assertThat(key).isNull();
        assertThat(GraphQLTypeUtil.simplePrint(stored.getType())).isEqualTo("Boolean!");
    }

    @Test
    void diskEncryption_showsDriveProtectorsKeyIdAndIncident() {
        // setup
        GraphQLObjectType diskEncryption = schema.getObjectType("DiskEncryption");

        // execution
        String drive = GraphQLTypeUtil.simplePrint(diskEncryption.getFieldDefinition("drive").getType());
        String protectors = GraphQLTypeUtil.simplePrint(diskEncryption.getFieldDefinition("protectors").getType());
        String keyId = GraphQLTypeUtil.simplePrint(diskEncryption.getFieldDefinition("keyProtectorId").getType());
        String incidentId = GraphQLTypeUtil.simplePrint(diskEncryption.getFieldDefinition("incidentId").getType());

        // verifications
        assertThat(drive).isEqualTo("String");
        assertThat(protectors).isEqualTo("[BitLockerProtector!]!");
        assertThat(keyId).isEqualTo("String");
        assertThat(incidentId).isEqualTo("ID");
    }

    @Test
    void recoveryKey_carriesItsKeyIdAndDrive() {
        // setup
        GraphQLObjectType recoveryKey = schema.getObjectType("RecoveryKey");

        // execution
        String keyId = GraphQLTypeUtil.simplePrint(recoveryKey.getFieldDefinition("keyProtectorId").getType());
        String drive = GraphQLTypeUtil.simplePrint(recoveryKey.getFieldDefinition("drive").getType());

        // verifications
        assertThat(keyId).isEqualTo("String");
        assertThat(drive).isEqualTo("String!");
    }

    @Test
    void revealRecoveryKey_isAMutationPerDevice() {
        // setup
        GraphQLFieldDefinition mutation = schema.getMutationType().getFieldDefinition("revealRecoveryKey");

        // execution
        String type = GraphQLTypeUtil.simplePrint(mutation.getType());

        // verifications
        assertThat(type).isEqualTo("RecoveryKey!");
        assertThat(GraphQLTypeUtil.simplePrint(mutation.getArgument("machineId").getType())).isEqualTo("String!");
        assertThat(schema.getQueryType().getFieldDefinition("revealRecoveryKey")).isNull();
    }

    @Test
    void wipeWindowsDeviceInput_requiresConfirmation() {
        // setup
        GraphQLInputObjectType input = schema.getTypeAs("WipeWindowsDeviceInput");

        // execution
        GraphQLType confirmation = input.getField("confirmation").getType();

        // verifications
        assertThat(GraphQLTypeUtil.simplePrint(confirmation)).isEqualTo("String!");
    }

    @Test
    void wipeMacDevice_requiresConfirmationAndReturnsTheDevice() {
        // setup
        GraphQLInputObjectType input = schema.getTypeAs("WipeMacDeviceInput");
        GraphQLFieldDefinition mutation = schema.getMutationType().getFieldDefinition("wipeMacDevice");

        // execution
        String confirmation = GraphQLTypeUtil.simplePrint(input.getField("confirmation").getType());
        String wiped = GraphQLTypeUtil.simplePrint(mutation.getType());

        // verifications
        assertThat(confirmation).isEqualTo("String!");
        assertThat(wiped).isEqualTo("Machine!");
    }

    @Test
    void lock_hasNoUnlockCommand() {
        // setup
        GraphQLEnumType lockState = schema.getTypeAs("DeviceLockState");
        GraphQLEnumType eventType = schema.getTypeAs("MdmDeviceEventType");

        // execution
        GraphQLFieldDefinition unlock = schema.getMutationType().getFieldDefinition("unlockWindowsDevice");

        // verifications
        assertThat(unlock).isNull();
        assertThat(lockState.getValue("UNLOCK_PENDING")).isNull();
        assertThat(eventType.getValue("UNLOCK_SENT")).isNull();
        assertThat(eventType.getValue("LOCK_FAILED")).isNotNull();
    }

    @Test
    void deviceLockState_hasLockFailed() {
        // setup
        GraphQLEnumType lockState = schema.getTypeAs("DeviceLockState");

        // execution
        List<String> values = lockState.getValues().stream().map(GraphQLEnumValueDefinition::getName).toList();

        // verifications
        assertThat(values).containsExactly("LOCK_PENDING", "LOCKED", "LOCK_FAILED");
    }

    @Test
    void lockWindowsDeviceInput_takesNoMessage() {
        // setup
        GraphQLInputObjectType input = schema.getTypeAs("LockWindowsDeviceInput");

        // execution
        GraphQLType machineId = input.getField("machineId").getType();

        // verifications
        assertThat(input.getField("message")).isNull();
        assertThat(machineId).isInstanceOf(GraphQLNonNull.class);
    }

    @Test
    void organizationLockScreenMessage_setPerOrganizationWithDefault() {
        // setup
        GraphQLFieldDefinition query = schema.getQueryType().getFieldDefinition("organizationLockScreenMessage");
        GraphQLFieldDefinition set = schema.getMutationType().getFieldDefinition("setOrganizationLockScreenMessage");
        GraphQLObjectType message = schema.getObjectType("OrganizationLockScreenMessage");

        // execution
        String type = GraphQLTypeUtil.simplePrint(query.getType());
        String setType = GraphQLTypeUtil.simplePrint(set.getType());
        String own = GraphQLTypeUtil.simplePrint(message.getFieldDefinition("message").getType());
        String effective = GraphQLTypeUtil.simplePrint(message.getFieldDefinition("effectiveMessage").getType());

        // verifications
        assertThat(type).isEqualTo("OrganizationLockScreenMessage!");
        assertThat(setType).isEqualTo(type);
        assertThat(GraphQLTypeUtil.simplePrint(set.getArgument("organizationId").getType())).isEqualTo("String!");
        assertThat(GraphQLTypeUtil.simplePrint(set.getArgument("message").getType())).isEqualTo("String");
        assertThat(own).isEqualTo("String");
        assertThat(effective).isEqualTo("String!");
    }

    @Test
    void deviceWipe_recordsWhenThePcRefusedIt() {
        // setup
        GraphQLObjectType wipe = schema.getObjectType("DeviceWipe");

        // execution
        String failedAt = GraphQLTypeUtil.simplePrint(wipe.getFieldDefinition("failedAt").getType());

        // verifications
        assertThat(failedAt).isEqualTo("Instant");
    }

    @Test
    void deviceFilters_extendedWithMdmAndEncryption() {
        // setup
        GraphQLObjectType filters = schema.getObjectType("DeviceFilters");
        GraphQLInputObjectType input = schema.getTypeAs("DeviceFilterInput");

        // execution
        String mdmOptions = GraphQLTypeUtil.simplePrint(filters.getFieldDefinition("mdmStatuses").getType());
        String encOptions = GraphQLTypeUtil.simplePrint(filters.getFieldDefinition("diskEncryptionStates").getType());
        String mdmInput = GraphQLTypeUtil.simplePrint(input.getField("mdmStatuses").getType());
        String encInput = GraphQLTypeUtil.simplePrint(input.getField("diskEncryptionStates").getType());

        // verifications
        assertThat(mdmOptions).isEqualTo("[DeviceFilterOption!]!");
        assertThat(encOptions).isEqualTo("[DeviceFilterOption!]!");
        assertThat(mdmInput).isEqualTo("[MdmStatus!]");
        assertThat(encInput).isEqualTo("[DiskEncryptionState!]");
    }

    @Test
    void windowsDiskEncryption_setByOrganizationsWithoutAnEnrollmentSwitch() {
        // setup
        GraphQLFieldDefinition query = schema.getQueryType().getFieldDefinition("windowsDiskEncryption");
        GraphQLFieldDefinition update = schema.getMutationType().getFieldDefinition("updateWindowsDiskEncryption");
        GraphQLInputObjectType input = schema.getTypeAs("UpdateWindowsDiskEncryptionInput");

        // execution
        String type = GraphQLTypeUtil.simplePrint(query.getType());
        String updated = GraphQLTypeUtil.simplePrint(update.getType());
        String organizationIds = GraphQLTypeUtil.simplePrint(input.getField("organizationIds").getType());

        // verifications
        assertThat(type).isEqualTo("WindowsDiskEncryption!");
        assertThat(updated).isEqualTo(type);
        assertThat(organizationIds).isEqualTo("[String!]!");
        assertThat(schema.getQueryType().getFieldDefinition("windowsMdmSettings")).isNull();
        assertThat(schema.getMutationType().getFieldDefinition("updateWindowsMdmSettings")).isNull();
    }

    @Test
    void windowsDiskEncryptionDevices_pagedAndFilteredByOrganizationAndState() {
        // setup
        GraphQLFieldDefinition query = schema.getQueryType().getFieldDefinition("windowsDiskEncryptionDevices");
        GraphQLObjectType row = schema.getObjectType("DiskEncryptionDeviceStatus");
        GraphQLObjectType connection = schema.getObjectType("DiskEncryptionDeviceConnection");

        // execution
        String type = GraphQLTypeUtil.simplePrint(query.getType());
        String organizationIds = GraphQLTypeUtil.simplePrint(query.getArgument("organizationIds").getType());
        String states = GraphQLTypeUtil.simplePrint(query.getArgument("states").getType());

        // verifications
        assertThat(type).isEqualTo("DiskEncryptionDeviceConnection!");
        assertThat(organizationIds).isEqualTo("[String!]");
        assertThat(states).isEqualTo("[DiskEncryptionState!]");
        assertThat(GraphQLTypeUtil.simplePrint(row.getFieldDefinition("machine").getType())).isEqualTo("Machine!");
        assertThat(GraphQLTypeUtil.simplePrint(row.getFieldDefinition("incidentId").getType())).isEqualTo("ID");
        assertThat(GraphQLTypeUtil.simplePrint(connection.getFieldDefinition("filteredCount").getType())).isEqualTo("Int!");
    }

    @Test
    void mdmProfileIncidentRule_optionalOnCreateAndUpdate() {
        // setup
        GraphQLInputObjectType create = schema.getTypeAs("CreateMdmProfileInput");
        GraphQLInputObjectType update = schema.getTypeAs("UpdateMdmProfileInput");
        GraphQLObjectType profile = schema.getObjectType("MdmProfile");

        // execution
        String onCreate = GraphQLTypeUtil.simplePrint(create.getField("incidentRule").getType());
        String onUpdate = GraphQLTypeUtil.simplePrint(update.getField("incidentRule").getType());
        String onProfile = GraphQLTypeUtil.simplePrint(profile.getFieldDefinition("incidentRule").getType());

        // verifications
        assertThat(onCreate).isEqualTo("MdmProfileIncidentRuleInput");
        assertThat(onUpdate).isEqualTo("MdmProfileIncidentRuleInput");
        assertThat(onProfile).isEqualTo("MdmProfileIncidentRule!");
    }

    @Test
    void updateMdmProfileIncidentDefaults_leavesExistingProfilesUnlessAsked() {
        // setup
        GraphQLFieldDefinition mutation = schema.getMutationType().getFieldDefinition("updateMdmProfileIncidentDefaults");

        // execution
        Object applyToExisting = mutation.getArgument("applyToExisting").getArgumentDefaultValue().getValue();
        String type = GraphQLTypeUtil.simplePrint(mutation.getType());

        // verifications
        assertThat(type).isEqualTo("MdmProfileIncidentRule!");
        assertThat(applyToExisting).isInstanceOf(BooleanValue.class);
        assertThat(((BooleanValue) applyToExisting).isValue()).isFalse();
    }

    @Test
    void retryMdmProfile_sendsTheProfileAgainToOnePc() {
        // setup
        GraphQLFieldDefinition mutation = schema.getMutationType().getFieldDefinition("retryMdmProfile");

        // execution
        String type = GraphQLTypeUtil.simplePrint(mutation.getType());

        // verifications
        assertThat(type).isEqualTo("MdmProfileDeviceStatus!");
        assertThat(GraphQLTypeUtil.simplePrint(mutation.getArgument("profileId").getType())).isEqualTo("ID!");
        assertThat(GraphQLTypeUtil.simplePrint(mutation.getArgument("machineId").getType())).isEqualTo("String!");
    }

    @Test
    void mdmProfileDevices_pagedPerProfile() {
        // setup
        GraphQLFieldDefinition query = schema.getQueryType().getFieldDefinition("mdmProfileDevices");

        // execution
        String type = GraphQLTypeUtil.simplePrint(query.getType());

        // verifications
        assertThat(type).isEqualTo("MdmProfileDeviceConnection!");
        assertThat(GraphQLTypeUtil.simplePrint(query.getArgument("profileId").getType())).isEqualTo("ID!");
    }

    @ParameterizedTest
    @ValueSource(strings = {"removeMdmProfileFromDevice", "addMdmProfileToDevice"})
    void profileExclusion_isAMutationPerProfileAndPc(String field) {
        // setup
        GraphQLFieldDefinition mutation = schema.getMutationType().getFieldDefinition(field);

        // execution
        String type = GraphQLTypeUtil.simplePrint(mutation.getType());

        // verifications
        assertThat(type).isEqualTo("MdmProfile!");
        assertThat(GraphQLTypeUtil.simplePrint(mutation.getArgument("profileId").getType())).isEqualTo("ID!");
        assertThat(GraphQLTypeUtil.simplePrint(mutation.getArgument("machineId").getType())).isEqualTo("String!");
    }

    @Test
    void mdmProfile_listsTheExcludedPcs() {
        // setup
        GraphQLObjectType profile = schema.getObjectType("MdmProfile");

        // execution
        String excluded = GraphQLTypeUtil.simplePrint(profile.getFieldDefinition("excludedDevices").getType());

        // verifications
        assertThat(excluded).isEqualTo("[Machine!]!");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PROFILE_REMOVED", "PROFILE_ADDED"})
    void mdmDeviceEventType_recordsProfileExclusion(String value) {
        // setup
        GraphQLEnumType eventType = schema.getTypeAs("MdmDeviceEventType");

        // execution
        GraphQLEnumValueDefinition definition = eventType.getValue(value);

        // verifications
        assertThat(definition).isNotNull();
    }

    @Test
    void mdmProfileDevices_filteredByOrganizationAndCounted() {
        // setup
        GraphQLFieldDefinition query = schema.getQueryType().getFieldDefinition("mdmProfileDevices");
        GraphQLObjectType connection = schema.getObjectType("MdmProfileDeviceConnection");

        // execution
        String organizationIds = GraphQLTypeUtil.simplePrint(query.getArgument("organizationIds").getType());
        String filteredCount = GraphQLTypeUtil.simplePrint(connection.getFieldDefinition("filteredCount").getType());

        // verifications
        assertThat(organizationIds).isEqualTo("[String!]");
        assertThat(filteredCount).isEqualTo("Int!");
    }

    @Test
    void updateMdmProfileInput_renamesButKeepsThePayload() {
        // setup
        GraphQLInputObjectType input = schema.getTypeAs("UpdateMdmProfileInput");

        // execution
        String name = GraphQLTypeUtil.simplePrint(input.getField("name").getType());

        // verifications
        assertThat(name).isEqualTo("String");
        assertThat(input.getField("payload")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DeviceMdmProfile", "MdmProfileDeviceStatus"})
    void profileStatus_carriesEachSettingsResult(String type) {
        // setup
        GraphQLObjectType status = schema.getObjectType(type);
        GraphQLObjectType setting = schema.getObjectType("MdmProfileSettingResult");

        // execution
        String settings = GraphQLTypeUtil.simplePrint(status.getFieldDefinition("settings").getType());

        // verifications
        assertThat(settings).isEqualTo("[MdmProfileSettingResult!]!");
        assertThat(GraphQLTypeUtil.simplePrint(setting.getFieldDefinition("locUri").getType())).isEqualTo("String!");
        assertThat(GraphQLTypeUtil.simplePrint(setting.getFieldDefinition("code").getType())).isEqualTo("Int");
        assertThat(GraphQLTypeUtil.simplePrint(setting.getFieldDefinition("status").getType())).isEqualTo("MdmProfileStatus!");
        assertThat(GraphQLTypeUtil.simplePrint(setting.getFieldDefinition("reportedAt").getType())).isEqualTo("Instant");
    }

    @Test
    void diskEncryption_saysWhetherBitLockerIsOnWhenNotRequired() {
        // setup
        GraphQLObjectType diskEncryption = schema.getObjectType("DiskEncryption");

        // execution
        String bitLockerOn = GraphQLTypeUtil.simplePrint(diskEncryption.getFieldDefinition("bitLockerOn").getType());

        // verifications
        assertThat(bitLockerOn).isEqualTo("Boolean");
    }

    @Test
    void deviceLock_recordsWhenAndWhyThePcRefusedIt() {
        // setup
        GraphQLObjectType lock = schema.getObjectType("DeviceLock");

        // execution
        String failedAt = GraphQLTypeUtil.simplePrint(lock.getFieldDefinition("failedAt").getType());
        String error = GraphQLTypeUtil.simplePrint(lock.getFieldDefinition("error").getType());

        // verifications
        assertThat(failedAt).isEqualTo("Instant");
        assertThat(error).isEqualTo("String");
    }

    @ParameterizedTest
    @ValueSource(strings = {"DeviceLock:requestedBy", "DeviceWipe:requestedBy", "MdmProfile:createdBy",
            "OrganizationLockScreenMessage:updatedBy", "WindowsDiskEncryption:updatedBy"})
    void actorId_comesWithTheUserItNames(String typeAndField) {
        // setup
        String[] parts = typeAndField.split(":");
        GraphQLObjectType type = schema.getObjectType(parts[0]);

        // execution
        GraphQLType user = type.getFieldDefinition(parts[1] + "User").getType();

        // verifications
        assertThat(GraphQLTypeUtil.simplePrint(user)).isEqualTo("User");
        assertThat(GraphQLTypeUtil.simplePrint(type.getFieldDefinition(parts[1]).getType())).startsWith("String");
    }

    @Test
    void mdmDeviceEvents_pagedPerDevice() {
        // setup
        GraphQLFieldDefinition query = schema.getQueryType().getFieldDefinition("mdmDeviceEvents");

        // execution
        String type = GraphQLTypeUtil.simplePrint(query.getType());

        // verifications
        assertThat(type).isEqualTo("MdmDeviceEventConnection!");
        assertThat(query.getArgument("machineId").getType()).isInstanceOf(GraphQLNonNull.class);
    }

    private static GraphQLScalarType passThroughScalar(String name) {
        return GraphQLScalarType.newScalar().name(name).coercing(new Coercing<Object, Object>() {
            @Override
            public Object serialize(Object input) {
                return input;
            }

            @Override
            public Object parseValue(Object input) {
                return input;
            }

            @Override
            public Object parseLiteral(Object input) {
                return input instanceof StringValue value ? value.getValue() : input;
            }
        }).build();
    }

    private static String read(String resource) throws Exception {
        try (InputStream in = MdmSchemaTest.class.getClassLoader().getResourceAsStream(resource)) {
            assertThat(in).as(resource).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void macLock_takesNoMessageAndGivesThePinOnlyByItsOwnMutation() {
        // setup
        GraphQLInputObjectType input = schema.getTypeAs("LockMacDeviceInput");
        GraphQLObjectType mutation = schema.getMutationType();

        // execution
        String locked = GraphQLTypeUtil.simplePrint(mutation.getFieldDefinition("lockMacDevice").getType());
        String revealed = GraphQLTypeUtil.simplePrint(mutation.getFieldDefinition("revealUnlockPin").getType());

        // verifications
        assertThat(input.getField("message")).isNull();
        assertThat(locked).isEqualTo("Machine!");
        assertThat(revealed).isEqualTo("UnlockPin!");
        assertThat(schema.getObjectType("DeviceLock").getFieldDefinition("pin")).isNull();
        assertThat(schema.getObjectType("DeviceMdm").getFieldDefinition("pin")).isNull();
    }
}
