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
import com.openframe.api.datafetcher.mdm.WindowsDiskEncryptionDataFetcher;
import com.openframe.api.integration.BaseMongoIntegrationTest;
import com.openframe.api.mapper.DeviceMdmResponseMapper;
import com.openframe.api.service.mdm.DiskEncryptionOrganizations;
import com.openframe.api.service.mdm.WindowsDiskEncryptionDevices;
import com.openframe.api.service.mdm.WindowsDiskEncryptionService;
import com.openframe.api.service.shared.CursorPageAssembler;
import com.openframe.data.document.device.BitLockerConversionStatus;
import com.openframe.data.document.device.DeviceDiskEncryption;
import com.openframe.data.document.device.DeviceMdmEnrollment;
import com.openframe.data.document.device.DeviceMdmEnrollmentState;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.mdm.WindowsDiskEncryptionSettings;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.organization.OrganizationStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.device.mdm.DiskEncryptionDeviceRepository;
import com.openframe.data.repository.mdm.WindowsDiskEncryptionSettingsRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.TenantIdProvider;
import graphql.ExecutionResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import com.netflix.graphql.dgs.DgsDataLoader;
import lombok.RequiredArgsConstructor;
import org.dataloader.BatchLoader;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.when;

@Tag("integration")
@SpringBootTest(classes = WindowsDiskEncryptionDevicesDgsIT.DevicesGraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "openframe.fe-feature-flag.windows-mdm-profiles=true")
@MockitoBean(types = WindowsDiskEncryptionService.class)
class WindowsDiskEncryptionDevicesDgsIT extends BaseMongoIntegrationTest {

    private static final String TENANT = "disk-encryption-devices-tenant";
    private static final String OTHER_TENANT = "disk-encryption-devices-foreign-tenant";
    private static final String NORTHWIND = "org-northwind";
    private static final String NOT_REQUIRED = "org-not-required";
    private static final String PATH = "$.windowsDiskEncryptionDevices.";
    private static final String QUERY = """
            query Devices($states: [DiskEncryptionState!], $first: Int, $after: String) {
              windowsDiskEncryptionDevices(states: $states, first: $first, after: $after) {
                edges { cursor node { machine { machineId } state error } }
                pageInfo { hasNextPage hasPreviousPage startCursor endCursor }
                filteredCount
              }
            }
            """;

    @Autowired private DgsQueryExecutor graphql;
    @Autowired private MongoTemplate mongo;
    @MockitoBean private WindowsDiskEncryptionSettingsRepository settingsRepository;
    @MockitoBean private OrganizationRepository organizationRepository;

    @AfterAll
    static void dropFixtureDatabase(@Autowired MongoTemplate mongo) {
        mongo.getDb().drop();
    }

    @BeforeEach
    void signIn() {
        Jwt user = Jwt.withTokenValue("fixture-user").header("alg", "none").subject("fixture-technician")
                .claim("tenant_id", TENANT).claim("roles", List.of("ADMIN")).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(user));
        WindowsDiskEncryptionSettings settings = WindowsDiskEncryptionSettings.builder()
                .organizationIds(List.of(NORTHWIND)).build();
        when(settingsRepository.findFirstBy()).thenReturn(Optional.of(settings));
        when(organizationRepository.findByOrganizationIdIn(anySet())).thenReturn(List.of(organization(NORTHWIND)));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void pagesTheRequiredOrganizationsPcsFailedFirstThroughGraphQl() {
        // setup
        insert(TENANT, "pc-a", NORTHWIND, encryption(BitLockerConversionStatus.FULLY_ENCRYPTED, true, null));
        insert(TENANT, "pc-b", NORTHWIND, encryption(null, false, "TPM not found"));
        insert(TENANT, "pc-c", NORTHWIND, encryption(BitLockerConversionStatus.ENCRYPTION_IN_PROGRESS, false, null));
        insert(TENANT, "pc-d", NOT_REQUIRED, encryption(null, false, "TPM not found"));
        insert(OTHER_TENANT, "pc-e", NORTHWIND, encryption(null, false, "TPM not found"));

        // execution
        DocumentContext first = readPage(Map.of("first", 2));
        String endCursor = first.read(PATH + "pageInfo.endCursor");
        DocumentContext second = readPage(Map.of("first", 2, "after", endCursor));
        DocumentContext encrypting = readPage(Map.of("states", List.of("ENCRYPTING", "NOT_MANAGED")));

        // verifications
        assertThat(first.<List<String>>read(PATH + "edges[*].node.machine.machineId")).containsExactly("pc-b", "pc-a");
        assertThat(first.<List<String>>read(PATH + "edges[*].node.state")).containsExactly("FAILED", "ENCRYPTED");
        assertThat(first.<String>read(PATH + "edges[0].node.error")).isEqualTo("TPM not found");
        assertThat(first.<Integer>read(PATH + "filteredCount")).isEqualTo(3);
        assertThat(first.<Boolean>read(PATH + "pageInfo.hasNextPage")).isTrue();
        assertThat(second.<List<String>>read(PATH + "edges[*].node.machine.machineId")).containsExactly("pc-c");
        assertThat(second.<List<String>>read(PATH + "edges[*].node.state")).containsExactly("ENCRYPTING");
        assertThat(second.<Boolean>read(PATH + "pageInfo.hasNextPage")).isFalse();
        assertThat(second.<Boolean>read(PATH + "pageInfo.hasPreviousPage")).isTrue();
        assertThat(encrypting.<List<String>>read(PATH + "edges[*].node.machine.machineId")).containsExactly("pc-c");
        assertThat(encrypting.<Integer>read(PATH + "filteredCount")).isEqualTo(1);
    }

    private DocumentContext readPage(Map<String, Object> variables) {
        ExecutionResult result = graphql.execute(QUERY, variables);
        assertThat(result.getErrors()).isEmpty();
        return JsonPath.parse(result.<Map<String, Object>>getData());
    }

    private void insert(String tenant, String machineId, String organizationId, DeviceDiskEncryption encryption) {
        Machine machine = new Machine();
        machine.setTenantId(tenant);
        machine.setMachineId(machineId);
        machine.setOrganizationId(organizationId);
        machine.setOsType(OsType.WINDOWS);
        machine.setStatus(DeviceStatus.ONLINE);
        machine.setMdmEnrollment(DeviceMdmEnrollment.builder().state(DeviceMdmEnrollmentState.MANAGED).build());
        machine.setDiskEncryption(encryption);
        mongo.insert(machine);
    }

    private static DeviceDiskEncryption encryption(BitLockerConversionStatus conversion, boolean keyStored,
                                                   String error) {
        return DeviceDiskEncryption.builder().required(true).conversionStatus(conversion)
                .recoveryKeyStored(keyStored).error(error).build();
    }

    private static Organization organization(String organizationId) {
        Organization organization = new Organization();
        organization.setOrganizationId(organizationId);
        organization.setStatus(OrganizationStatus.ACTIVE);
        return organization;
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            MongoAutoConfiguration.class, JacksonAutoConfiguration.class})
    @Import({WindowsDiskEncryptionDataFetcher.class, WindowsDiskEncryptionDevices.class,
            DiskEncryptionOrganizations.class, DiskEncryptionDeviceRepository.class, DeviceMdmResponseMapper.class,
            CursorPageAssembler.class, DgsAuthPrincipalArgumentResolver.class, InstantScalarConfig.class, DateScalarConfig.class,
            LongScalarConfig.class, JsonScalarConfig.class, MongoMachineLoader.class})
    static class DevicesGraphQlApp {

        @Bean
        TenantIdProvider tenantIdProvider() {
            return () -> TENANT;
        }

        @Bean
        MongoTemplate mongoTemplate(MongoClient client) {
            return new MongoTemplate(client, "disk_encryption_devices_" + UUID.randomUUID());
        }
    }

    @DgsDataLoader(name = "machineDataLoader")
    @RequiredArgsConstructor
    static class MongoMachineLoader implements BatchLoader<String, Machine> {

        private final MongoTemplate mongo;

        @Override
        public CompletionStage<List<Machine>> load(List<String> machineIds) {
            Query byIds = Query.query(Criteria.where("machineId").in(machineIds));
            Map<String, Machine> machines = mongo.find(byIds, Machine.class).stream()
                    .collect(Collectors.toMap(Machine::getMachineId, Function.identity()));
            List<Machine> loaded = machineIds.stream().map(machines::get).toList();
            return CompletableFuture.completedFuture(loaded);
        }
    }
}
