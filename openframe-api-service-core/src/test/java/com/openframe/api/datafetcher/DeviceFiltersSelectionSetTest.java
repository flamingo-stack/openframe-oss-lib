package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsDataFetchingEnvironment;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.api.dto.device.DeviceFilterFacet;
import com.openframe.api.dto.device.DeviceFilters;
import com.openframe.api.mapper.GraphQLDeviceMapper;
import com.openframe.api.service.device.ChocolateyDecisionService;
import com.openframe.api.service.device.DeviceFilterService;
import com.openframe.api.service.device.DeviceService;
import com.openframe.api.service.device.MachinePackageManagerService;
import com.openframe.api.service.FleetVulnerabilityStatusService;
import com.openframe.api.service.NotificationRecipientResolver;
import com.openframe.api.service.TagService;
import com.openframe.data.config.ClientVersionThreshold;
import com.openframe.data.service.rmm.software.PackageManagerAvailability;
import com.openframe.data.service.ToolOsSupportService;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.schema.GraphQLSchema;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static com.openframe.api.dto.device.DeviceFilterFacet.CLIENT_OUTDATED;
import static com.openframe.api.dto.device.DeviceFilterFacet.CONNECTIVITY;
import static com.openframe.api.dto.device.DeviceFilterFacet.DEVICE_TYPES;
import static com.openframe.api.dto.device.DeviceFilterFacet.DIRECTORY_SOURCES;
import static com.openframe.api.dto.device.DeviceFilterFacet.DISK_ENCRYPTION_STATES;
import static com.openframe.api.dto.device.DeviceFilterFacet.FILTERED_COUNT;
import static com.openframe.api.dto.device.DeviceFilterFacet.MDM_STATUSES;
import static com.openframe.api.dto.device.DeviceFilterFacet.ORGANIZATION_IDS;
import static com.openframe.api.dto.device.DeviceFilterFacet.OS_TYPES;
import static com.openframe.api.dto.device.DeviceFilterFacet.STATUSES;
import static com.openframe.api.dto.device.DeviceFilterFacet.TAG_KEYS;
import static com.openframe.api.dto.device.DeviceFilterFacet.USER_LINKS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * The narrowing in {@link DeviceDataFetcher#deviceFilters} rests entirely on
 * {@code DataFetchingFieldSelectionSet.contains(field)} answering correctly. If it under-reports,
 * a facet is silently skipped and the UI shows zeroes with no error anywhere — so this drives a
 * REAL graphql-java execution rather than a hand-built selection set, and covers the two shapes a
 * unit test would miss: fragments (which is how every Relay document is compiled) and aliases.
 */
@ExtendWith(MockitoExtension.class)
class DeviceFiltersSelectionSetTest {

    /**
     * Mirrors the {@code DeviceFilters} block of {@code schema/device.graphqls}, with the fields
     * made nullable so the stub resolver doesn't have to populate them.
     * {@link #everyFacetFieldIsRealInTheProductionSchema()} guards against drift.
     */
    private static final String SDL = """
            type Query { deviceFilters: DeviceFilters }
            type DeviceFilters {
                statuses: [DeviceFilterOption]
                connectivity: [DeviceFilterOption]
                clientOutdated: [DeviceFilterOption]
                deviceTypes: [DeviceFilterOption]
                osTypes: [DeviceFilterOption]
                organizationIds: [DeviceFilterOption]
                tagKeys: [TagFilterOption]
                directorySources: [DeviceFilterOption]
                userLinks: [DeviceFilterOption]
                mdmStatuses: [DeviceFilterOption]
                diskEncryptionStates: [DeviceFilterOption]
                filteredCount: Int
            }
            type DeviceFilterOption { value: String label: String count: Int }
            type TagFilterOption { key: String value: String count: Int }
            """;

    @Mock private DeviceService deviceService;
    @Mock private DeviceFilterService deviceFilterService;
    @Mock private TagService tagService;
    @Mock private GraphQLDeviceMapper mapper;
    @Mock private FleetVulnerabilityStatusService fleetVulnerabilityStatusService;
    @Mock private PackageManagerAvailability packageManagerAvailability;
    @Mock private MachinePackageManagerService machinePackageManagerService;
    @Mock private ToolOsSupportService toolOsSupportService;
    @Mock private ChocolateyDecisionService chocolateyDecisionService;

    @Captor private ArgumentCaptor<Set<DeviceFilterFacet>> facetsCaptor;

    private GraphQL graphQL;

    @BeforeEach
    void setUp() {
        graphQL = graphQL(new MockEnvironment());
    }

    private GraphQL graphQL(MockEnvironment environment) {
        WindowsMdmProfilesFlag windowsMdm = new WindowsMdmProfilesFlag(environment);
        DeviceDataFetcher dataFetcher = new DeviceDataFetcher(deviceService, deviceFilterService, tagService,
                fleetVulnerabilityStatusService, mapper, packageManagerAvailability, machinePackageManagerService,
                new RelayIdCodec(),
                new NotificationRecipientResolver(), new ClientVersionThreshold("1.6.0"),
                toolOsSupportService, chocolateyDecisionService, windowsMdm);

        TypeDefinitionRegistry registry = new SchemaParser().parse(SDL);
        RuntimeWiring wiring = RuntimeWiring.newRuntimeWiring()
                .type("Query", builder -> builder.dataFetcher("deviceFilters",
                        env -> dataFetcher.deviceFilters(null, new DgsDataFetchingEnvironment(env, new GenericApplicationContext()))))
                .build();
        GraphQLSchema schema = new SchemaGenerator().makeExecutableSchema(registry, wiring);
        return GraphQL.newGraphQL(schema).build();
    }

    /**
     * Stubbed here rather than in {@code setUp} so the schema-drift test, which never executes a
     * query, doesn't trip Mockito's strict unnecessary-stubbing check.
     */
    private Set<DeviceFilterFacet> facetsFor(String query) {
        when(deviceFilterService.getDeviceFilters(any(DeviceFilterCriteria.class), facetsCaptor.capture()))
                .thenReturn(CompletableFuture.completedFuture(DeviceFilters.builder().build()));
        when(mapper.toDeviceFilterCriteria(any())).thenReturn(DeviceFilterCriteria.builder().build());

        ExecutionResult result = graphQL.execute(query);
        assertThat(result.getErrors()).isEmpty();
        return facetsCaptor.getValue();
    }

    @Test
    void filteredCountOnly_narrowsToOneFacet() {
        // The onboarding auto-detect query. Used to cost six Pinot round trips for one integer.
        assertThat(facetsFor("{ deviceFilters { filteredCount } }")).containsExactly(FILTERED_COUNT);
    }

    @Test
    void dashboardCounterSelection_narrowsToTwoFacets() {
        assertThat(facetsFor("{ deviceFilters { statuses { value count } filteredCount } }"))
                .containsExactlyInAnyOrder(STATUSES, FILTERED_COUNT);
    }

    @Test
    void customersOverviewSelection_narrowsToOneFacet() {
        assertThat(facetsFor("{ deviceFilters { organizationIds { value count } } }"))
                .containsExactly(ORGANIZATION_IDS);
    }

    @Test
    void filterUiSelection_stillGetsEveryFacet() {
        assertThat(facetsFor("""
                { deviceFilters {
                    statuses { value count }
                    connectivity { value count }
                    clientOutdated { value count }
                    deviceTypes { value count }
                    osTypes { value count }
                    organizationIds { value count }
                    tagKeys { key value count }
                    directorySources { value count }
                    userLinks { value count }
                    filteredCount
                } }"""))
                .containsExactlyInAnyOrder(STATUSES, CONNECTIVITY, CLIENT_OUTDATED, DEVICE_TYPES, OS_TYPES,
                        ORGANIZATION_IDS, TAG_KEYS, DIRECTORY_SOURCES, USER_LINKS, FILTERED_COUNT);
    }

    @Test
    void outdatedClientBannerSelection_narrowsToOneFacet() {
        assertThat(facetsFor("{ deviceFilters { clientOutdated { value count } } }"))
                .containsExactly(CLIENT_OUTDATED);
    }

    @Test
    void directoryColumnsSelection_narrowsToTheirTwoFacets() {
        // The SOURCES and USER filters of the devices list ask for these two alone
        assertThat(facetsFor("{ deviceFilters { directorySources { value count } userLinks { value count } } }"))
                .containsExactlyInAnyOrder(DIRECTORY_SOURCES, USER_LINKS);
    }

    @Test
    void windowsMdmColumnsSelection_withWindowsMdmOff_queriesNoMdmFacet() {
        assertThat(facetsFor("{ deviceFilters { mdmStatuses { value } diskEncryptionStates { value } filteredCount } }"))
                .containsExactly(FILTERED_COUNT);
    }

    @Test
    void windowsMdmColumnsSelection_withWindowsMdmOn_queriesBothMdmFacets() {
        // setup
        MockEnvironment windowsMdmOn = new MockEnvironment()
                .withProperty(WindowsMdmProfilesFlag.PREFIX + "." + WindowsMdmProfilesFlag.KEY, "true");
        graphQL = graphQL(windowsMdmOn);

        // execution
        Set<DeviceFilterFacet> facets = facetsFor("{ deviceFilters { mdmStatuses { value } diskEncryptionStates { value } } }");

        // verifications
        assertThat(facets).containsExactlyInAnyOrder(MDM_STATUSES, DISK_ENCRYPTION_STATES);
    }

    @Test
    void fieldsInsideFragments_areDetected() {
        // Relay compiles its documents into fragment spreads, so a selection-set check that only
        // saw inline fields would silently drop every facet the device filter UI asks for.
        assertThat(facetsFor("""
                { deviceFilters { ...counts ... on DeviceFilters { organizationIds { value } } } }
                fragment counts on DeviceFilters { statuses { value } filteredCount }"""))
                .containsExactlyInAnyOrder(STATUSES, FILTERED_COUNT, ORGANIZATION_IDS);
    }

    @Test
    void aliasedFields_areDetectedByTheirRealName() {
        assertThat(facetsFor("{ deviceFilters { byStatus: statuses { value } total: filteredCount } }"))
                .containsExactlyInAnyOrder(STATUSES, FILTERED_COUNT);
    }

    @Test
    void everyFacetFieldIsRealInTheProductionSchema() throws Exception {
        String schema;
        try (InputStream in = getClass().getResourceAsStream("/schema/device.graphqls")) {
            assertThat(in).as("schema/device.graphqls on the test classpath").isNotNull();
            schema = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String mdmSchema;
        try (InputStream in = getClass().getResourceAsStream("/schema/mdm.graphqls")) {
            assertThat(in).as("schema/mdm.graphqls on the test classpath").isNotNull();
            mdmSchema = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String deviceFiltersType = typeBody(schema, "type DeviceFilters {") + typeBody(mdmSchema, "extend type DeviceFilters {");

        for (DeviceFilterFacet facet : DeviceFilterFacet.values()) {
            assertThat(deviceFiltersType)
                    .as("DeviceFilterFacet.%s maps to a field that must exist on type DeviceFilters", facet)
                    .contains(facet.graphQlField() + ":");
        }
    }

    private static String typeBody(String schema, String declaration) {
        String type = schema.substring(schema.indexOf(declaration));
        return type.substring(0, type.indexOf('}'));
    }
}
