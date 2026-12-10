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
import com.openframe.api.service.mdm.WindowsDeviceMdmReader;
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
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.graphql.relay.RelayAutoConfiguration;
import com.openframe.graphql.relay.RelayIdCodec;
import graphql.ExecutionResult;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Instant;
import java.util.List;
import java.util.Map;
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
@MockitoBean(types = {MachineRepository.class, WindowsDeviceMdmReader.class, WindowsProfileTargetResolver.class,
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

    @Autowired private DgsQueryExecutor graphql;
    @Autowired private MongoTemplate mongo;
    @Autowired private RelayIdCodec ids;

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

        Jwt user = Jwt.withTokenValue("fixture-user").header("alg", "none").subject("fixture-technician")
                .claim("tenant_id", TENANT).claim("roles", List.of("ADMIN")).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(user));
        try {
            assertPages(expected);
            assertUnfilteredPage();
        } finally {
            SecurityContextHolder.clearContext();
        }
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
        ExecutionResult result = graphql.execute(CONNECTION_QUERY, variables);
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
