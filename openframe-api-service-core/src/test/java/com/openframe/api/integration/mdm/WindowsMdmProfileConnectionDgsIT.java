package com.openframe.api.integration.mdm;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.mongodb.client.MongoClient;
import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DateScalarConfig;
import com.openframe.api.config.DgsAuthPrincipalArgumentResolver;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.config.JsonScalarConfig;
import com.openframe.api.config.LongScalarConfig;
import com.openframe.api.datafetcher.WindowsMdmProfileDataFetcher;
import com.openframe.api.integration.BaseMongoIntegrationTest;
import com.openframe.api.service.mdm.WindowsMdmProfileDashboardService;
import com.openframe.api.service.mdm.WindowsMdmProfileInputMapperImpl;
import com.openframe.api.service.mdm.WindowsMdmProfileReader;
import com.openframe.api.service.mdm.WindowsMdmProfileReservationMapper;
import com.openframe.api.service.mdm.WindowsMdmProfileService;
import com.openframe.api.service.mdm.WindowsMdmProfileViewMapperImpl;
import com.openframe.api.service.mdm.WindowsProfilePayloadValidator;
import com.openframe.api.service.mdm.WindowsProfileTargetResolver;
import com.openframe.api.service.mdm.WindowsProfileTicketRuleValidator;
import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.device.mdm.WindowsProfileDeviceStatus;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import com.openframe.data.document.tool.ConnectionStatus;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.mdm.WindowsMdmProfileStore;
import com.openframe.data.repository.device.mdm.WindowsProfileDeviceStatusRepository;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.graphql.relay.RelayAutoConfiguration;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.data.document.device.mdm.WindowsMdmProfileFailurePolicy;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import graphql.ExecutionResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.ACTIVE;
import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.DELETING;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFIED;
import static com.openframe.graphql.relay.NodeType.ORGANIZATION;
import static java.util.Locale.ROOT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.parallel.ExecutionMode.CONCURRENT;

@Tag("integration")
@Execution(CONCURRENT)
@SpringBootTest(classes = WindowsMdmProfileConnectionDgsIT.ProfilesGraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "openframe.fe-feature-flag.windows-mdm-profiles=true")
@MockitoBean(types = {MachineRepository.class, WindowsProfileTargetResolver.class,
        FleetMdmClientProvider.class, WindowsProfilePayloadValidator.class, WindowsProfileTicketRuleValidator.class,
        WindowsMdmProfileReservationMapper.class})
class WindowsMdmProfileConnectionDgsIT extends BaseMongoIntegrationTest {

    private static final String TENANT = "mdm-page-tenant";
    private static final String OTHER_TENANT = "mdm-page-foreign-tenant";
    private static final String CUSTOMER = "customer-a";
    private static final String OTHER_CUSTOMER = "customer-b";
    private static final String UNASSIGNED_CUSTOMER = "catalog-only";
    private static final String PARTIAL_NAME = "  [UsB]  ";
    private static final String OTHER_CUSTOMER_PROFILE = "00 [USB] other customer";
    private static final int PAGE_SIZE = 20;
    private static final int MATCHING_PROFILES = PAGE_SIZE + 1;
    private static final String CONNECTION_PATH = "$.mdmProfilesConnection.";
    private static final String DEVICE_CONNECTION_PATH = "$.mdmProfileDevices.";
    private static final String DEVICE_PAGE_QUERY = """
            query ProfileDevices($profile: ID!, $organizations: [String!], $statuses: [MdmProfileStatus!],
                                 $after: String, $includeCount: Boolean!) {
              mdmProfileDevices(profileId: $profile, organizationIds: $organizations, statuses: $statuses, first: 1,
                                after: $after) {
                edges { node { machine { machineId } } }
                pageInfo { endCursor hasNextPage }
                filteredCount @include(if: $includeCount)
              }
            }
            """;
    private static final String CONNECTION_QUERY = """
            query ProfilesPage($search: String, $filter: MdmProfileFilterInput, $first: Int, $after: String,
                               $last: Int, $before: String) {
              mdmProfilesConnection(platform: WINDOWS, search: $search, filter: $filter, first: $first, after: $after,
                                    last: $last, before: $before) {
                edges { cursor node { name failed } }
                pageInfo { hasNextPage hasPreviousPage startCursor endCursor }
                filteredCount
                organizationIds
              }
            }
            """;

    private static final String INCIDENT_DEFAULTS_MUTATION = """
            mutation Defaults($input: MdmProfileIncidentRuleInput!, $applyToExisting: Boolean) {
              updateMdmProfileIncidentDefaults(input: $input, applyToExisting: $applyToExisting) { severity }
            }
            """;

    @Autowired private DgsQueryExecutor graphql;
    @Autowired private MongoTemplate mongo;
    @Autowired private RelayIdCodec ids;

    @BeforeEach
    void authenticateTechnician() {
        Jwt user = Jwt.withTokenValue("fixture-user").header("alg", "none").subject("fixture-technician")
                .claim("tenant_id", TENANT).claim("roles", List.of("ADMIN")).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(user));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @AfterAll
    static void dropFixtureDatabase(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @Test
    void searchesFiltersAndPagesTheTenantProfilesThroughGraphQl() {
        List<String> expected = IntStream.rangeClosed(1, MATCHING_PROFILES)
                .mapToObj(index -> "%02d [USB]".formatted(index)).toList();
        IntStream.rangeClosed(1, MATCHING_PROFILES).forEach(index -> addMatchingProfile(index, expected.get(index - 1)));
        addExcludedProfiles();

        assertPages(expected);
        assertUnfilteredPage();
    }

    @Test
    void mdmProfileDevices_customerAndStatusFilters_countAllMatchesAcrossPages() {
        // setup
        String profileId = "w-device-count";
        insertProfile(TENANT, profileId, "Video policy", List.of(CUSTOMER, OTHER_CUSTOMER), ACTIVE);
        insertDevice(TENANT, profileId, CUSTOMER, 101, FAILED);
        insertDevice(TENANT, profileId, CUSTOMER, 102, FAILED);
        insertDevice(TENANT, profileId, OTHER_CUSTOMER, 103, FAILED);
        insertDevice(TENANT, profileId, CUSTOMER, 104, VERIFIED);

        // execution
        DocumentContext first = readDevicePage(Map.of("profile", profileId, "organizations", List.of(CUSTOMER),
                "statuses", List.of(FAILED.name()), "includeCount", true));
        String nextCursor = first.read(DEVICE_CONNECTION_PATH + "pageInfo.endCursor");
        DocumentContext second = readDevicePage(Map.of("profile", profileId, "organizations", List.of(CUSTOMER),
                "statuses", List.of(FAILED.name()), "includeCount", true, "after", nextCursor));
        DocumentContext noMatches = readDevicePage(Map.of("profile", profileId,
                "organizations", List.of(OTHER_CUSTOMER), "statuses", List.of(VERIFIED.name()), "includeCount", true));

        // verifications
        assertThat(first.<List<String>>read(DEVICE_CONNECTION_PATH + "edges[*].node.machine.machineId"))
                .containsExactly("machine-101");
        assertThat(first.<Integer>read(DEVICE_CONNECTION_PATH + "filteredCount")).isEqualTo(2);
        assertThat(first.<Boolean>read(DEVICE_CONNECTION_PATH + "pageInfo.hasNextPage")).isTrue();
        assertThat(second.<List<String>>read(DEVICE_CONNECTION_PATH + "edges[*].node.machine.machineId"))
                .containsExactly("machine-102");
        assertThat(second.<Integer>read(DEVICE_CONNECTION_PATH + "filteredCount")).isEqualTo(2);
        assertThat(second.<Boolean>read(DEVICE_CONNECTION_PATH + "pageInfo.hasNextPage")).isFalse();
        assertThat(noMatches.<Integer>read(DEVICE_CONNECTION_PATH + "filteredCount")).isZero();
    }

    @Test
    void mdmProfileDevices_customerFilter_appliesBeforePagination() {
        // setup
        String profileId = "w-device-customers";
        insertProfile(TENANT, profileId, "Storage policy", List.of(CUSTOMER, OTHER_CUSTOMER), ACTIVE);
        insertDevice(TENANT, profileId, CUSTOMER, 201, FAILED);
        insertDevice(TENANT, profileId, OTHER_CUSTOMER, 202, FAILED);
        insertDevice(OTHER_TENANT, profileId, "foreign-customer", 203, FAILED);

        // execution
        DocumentContext selected = readDevicePage(Map.of("profile", profileId,
                "organizations", List.of(OTHER_CUSTOMER), "includeCount", false));
        DocumentContext unassigned = readDevicePage(Map.of("profile", profileId,
                "organizations", List.of(UNASSIGNED_CUSTOMER), "includeCount", false));
        DocumentContext foreign = readDevicePage(Map.of("profile", profileId,
                "organizations", List.of("foreign-customer"), "includeCount", false));

        // verifications
        assertThat(selected.<List<String>>read(DEVICE_CONNECTION_PATH + "edges[*].node.machine.machineId"))
                .containsExactly("machine-202");
        assertThat(selected.<Boolean>read(DEVICE_CONNECTION_PATH + "pageInfo.hasNextPage")).isFalse();
        assertThat(unassigned.<List<String>>read(DEVICE_CONNECTION_PATH + "edges")).isEmpty();
        assertThat(foreign.<List<String>>read(DEVICE_CONNECTION_PATH + "edges")).isEmpty();
    }

    @Test
    void updateMdmProfileIncidentDefaults_personLimitedToOneCustomer_refusedAndNothingStored() {
        // setup
        String profileId = "w-defaults-limited";
        insertProfile(TENANT, profileId, "Defaults policy", List.of(CUSTOMER), ACTIVE);
        Jwt user = Jwt.withTokenValue("fixture-user").header("alg", "none").subject("fixture-technician")
                .claim("tenant_id", TENANT).claim("roles", List.of()).build();
        SecurityContextHolder.getContext().setAuthentication(new AccessJwtAuthentication(new JwtAuthenticationToken(user),
                new Access.WithRole(PrincipalType.STAFF, BuiltInRole.TECHNICIAN.getId(),
                        BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.of(Set.of(CUSTOMER)))));

        // execution
        ExecutionResult result = graphql.execute(INCIDENT_DEFAULTS_MUTATION, Map.of("applyToExisting", true,
                "input", Map.of("createIncident", false, "severity", "HIGH", "createTicket", false)));

        // verifications
        assertThat(result.getErrors()).singleElement()
                .satisfies(error -> assertThat(error.getMessage()).contains("every customer"));
        assertThat(mongo.find(new Query(), WindowsMdmProfileFailurePolicy.class)).isEmpty();
        assertThat(mongo.findById(profileId, WindowsMdmProfile.class).getIncidentRule())
                .isEqualTo(MdmProfileIncidentRule.DEFAULT);
    }

    private void assertPages(List<String> expected) {
        Map<String, Object> filters = Map.of("organizationIds", List.of(ids.encode(ORGANIZATION, CUSTOMER)),
                "statuses", List.of(FAILED.name()));
        DocumentContext first = readPage(Map.of("search", PARTIAL_NAME, "filter", filters, "first", PAGE_SIZE));
        String firstEnd = first.read(CONNECTION_PATH + "pageInfo.endCursor");
        DocumentContext second = readPage(Map.of("search", PARTIAL_NAME, "filter", filters,
                "first", PAGE_SIZE, "after", firstEnd));
        String secondStart = second.read(CONNECTION_PATH + "pageInfo.startCursor");
        DocumentContext previous = readPage(Map.of("search", PARTIAL_NAME, "filter", filters,
                "last", PAGE_SIZE, "before", secondStart));

        assertThat(first.<List<String>>read(CONNECTION_PATH + "edges[*].node.name"))
                .containsExactlyElementsOf(expected.subList(0, PAGE_SIZE));
        assertThat(first.<List<Integer>>read(CONNECTION_PATH + "edges[*].node.failed")).containsOnly(1);
        assertThat(first.<Integer>read(CONNECTION_PATH + "filteredCount")).isEqualTo(MATCHING_PROFILES);
        assertThat(first.<Boolean>read(CONNECTION_PATH + "pageInfo.hasNextPage")).isTrue();
        assertThat(first.<Boolean>read(CONNECTION_PATH + "pageInfo.hasPreviousPage")).isFalse();
        assertThat(first.<List<String>>read(CONNECTION_PATH + "organizationIds"))
                .containsExactlyInAnyOrder(CUSTOMER, OTHER_CUSTOMER, UNASSIGNED_CUSTOMER);
        assertThat(second.<List<String>>read(CONNECTION_PATH + "edges[*].node.name")).containsExactly(expected.getLast());
        assertThat(second.<Integer>read(CONNECTION_PATH + "filteredCount")).isEqualTo(MATCHING_PROFILES);
        assertThat(second.<Boolean>read(CONNECTION_PATH + "pageInfo.hasNextPage")).isFalse();
        assertThat(second.<Boolean>read(CONNECTION_PATH + "pageInfo.hasPreviousPage")).isTrue();
        assertThat(previous.<List<String>>read(CONNECTION_PATH + "edges[*].node.name"))
                .containsExactlyElementsOf(expected.subList(0, PAGE_SIZE));
    }

    private DocumentContext readPage(Map<String, Object> variables) {
        return readGraphQl(CONNECTION_QUERY, variables);
    }

    private DocumentContext readDevicePage(Map<String, Object> variables) {
        return readGraphQl(DEVICE_PAGE_QUERY, variables);
    }

    private DocumentContext readGraphQl(String query, Map<String, Object> variables) {
        ExecutionResult result = graphql.execute(query, variables);
        assertThat(result.getErrors()).isEmpty();
        return JsonPath.parse(result.<Map<String, Object>>getData());
    }

    private void assertUnfilteredPage() {
        DocumentContext first = readPage(Map.of("first", 1));
        assertThat(first.<List<String>>read(CONNECTION_PATH + "edges[*].node.name"))
                .containsExactly(OTHER_CUSTOMER_PROFILE);
        assertThat(first.<List<Integer>>read(CONNECTION_PATH + "edges[*].node.failed")).containsExactly(1);
        assertThat(first.<Boolean>read(CONNECTION_PATH + "pageInfo.hasNextPage")).isTrue();
    }

    private void addMatchingProfile(int index, String name) {
        String profileId = "w-page-" + index;
        List<String> customers = index == 1 ? List.of(CUSTOMER, OTHER_CUSTOMER) : List.of(CUSTOMER);
        insertProfile(TENANT, profileId, name, customers, ACTIVE);
        insertDevice(TENANT, profileId, index == 1 ? OTHER_CUSTOMER : CUSTOMER, index, FAILED);
    }

    private void addExcludedProfiles() {
        insertProfile(TENANT, "w-literal-decoy", "00 USB", List.of(CUSTOMER), ACTIVE);
        insertDevice(TENANT, "w-literal-decoy", CUSTOMER, 91, FAILED);
        insertProfile(TENANT, "w-no-match-customer", OTHER_CUSTOMER_PROFILE, List.of(UNASSIGNED_CUSTOMER), ACTIVE);
        insertDevice(TENANT, "w-no-match-customer", UNASSIGNED_CUSTOMER, 92, FAILED);
        insertProfile(TENANT, "w-no-match-status", "00 [USB] verified", List.of(CUSTOMER), ACTIVE);
        insertDevice(TENANT, "w-no-match-status", CUSTOMER, 93, VERIFIED);
        insertProfile(OTHER_TENANT, "w-foreign", "00 [USB] foreign", List.of("foreign-customer"), ACTIVE);
        insertDevice(OTHER_TENANT, "w-foreign", "foreign-customer", 94, FAILED);
        insertProfile(TENANT, "w-deleting", "00 [USB] deleting", List.of("deleted-customer"), DELETING);
        insertDevice(TENANT, "w-deleting", "deleted-customer", 95, FAILED);
    }

    private void insertProfile(String tenant, String id, String name, List<String> customers,
                               WindowsMdmProfile.State state) {
        mongo.insert(WindowsMdmProfile.builder().id(id).tenantId(tenant).name(name).nameKey(name.toLowerCase(ROOT))
                .organizationIds(customers).incidentRule(MdmProfileIncidentRule.DEFAULT).state(state).createdAt(Instant.now())
                .build());
    }

    private void insertDevice(String tenant, String profileId, String customer, int hostId, WindowsProfileStatus result) {
        String machineId = "machine-" + hostId;
        Machine machine = new Machine();
        machine.setTenantId(tenant);
        machine.setMachineId(machineId);
        machine.setOrganizationId(customer);
        machine.setStatus(DeviceStatus.MANAGED);
        mongo.insert(machine);

        ToolConnection connection = new ToolConnection();
        connection.setTenantId(tenant);
        connection.setMachineId(machineId);
        connection.setToolType(ToolType.FLEET_MDM);
        connection.setStatus(ConnectionStatus.CONNECTED);
        connection.setAgentToolId(Integer.toString(hostId));
        mongo.insert(connection);

        WindowsProfileDeviceStatus status = new WindowsProfileDeviceStatus();
        status.setTenantId(tenant);
        status.setProfileUuid(profileId);
        status.setMachineId(machineId);
        status.setFleetHostId(hostId);
        status.setStatus(result);
        mongo.insert(status);
    }

    @SpringBootConfiguration
    @EnableMongoRepositories(basePackageClasses = WindowsProfileDeviceStatusRepository.class)
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            MongoAutoConfiguration.class, JacksonAutoConfiguration.class, RelayAutoConfiguration.class})
    @Import({WindowsMdmProfileDataFetcher.class, WindowsMdmProfileDashboardService.class, WindowsMdmProfileReader.class,
            WindowsMdmProfileService.class, WindowsMdmProfileStore.class, WindowsProfileStatusReadRepository.class,
            WindowsMdmProfileInputMapperImpl.class, WindowsMdmProfileViewMapperImpl.class, WindowsMdmProfilesFlag.class,
            DgsAuthPrincipalArgumentResolver.class, InstantScalarConfig.class, DateScalarConfig.class,
            LongScalarConfig.class, JsonScalarConfig.class})
    static class ProfilesGraphQlApp {

        @Bean
        TenantIdProvider tenantIdProvider() {
            return () -> TENANT;
        }

        @Bean
        MongoTemplate mongoTemplate(MongoClient client) {
            return new MongoTemplate(client, "mdm_profile_connection_" + UUID.randomUUID());
        }
    }
}
