package com.openframe.api.datafetcher.rmm;

import com.netflix.graphql.dgs.internal.DefaultInputObjectMapper;
import com.netflix.graphql.dgs.internal.InputObjectMapper;
import com.openframe.api.dto.device.DeviceFilterCriteria;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyAllAssignableDevicesInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.data.document.device.DeviceStatus;
import com.openframe.data.document.device.DeviceType;
import com.openframe.data.document.device.DirectorySource;
import com.openframe.data.document.device.DirectoryUserLink;
import com.openframe.data.document.device.TelemetryStatus;
import com.openframe.data.document.rmm.script.OsType;
import graphql.language.InputObjectTypeDefinition;
import graphql.language.InputObjectTypeExtensionDefinition;
import graphql.language.InputValueDefinition;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.beans.PropertyDescriptor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

// WARNING: allAssignableDevices.filter is bound by DGS straight to DeviceFilterCriteria, not through
// GraphQLDeviceMapper as the filter arguments of the queries are.
class OsUpdatePolicyInputBindingTest {

    // WARNING: a field leaves this list the day GraphQLDeviceMapper stops refusing it; until then Add All Devices
    // does not read it.
    private static final List<String> FIELDS_GRAPHQL_DEVICE_MAPPER_REFUSES = List.of("mdmStates", "diskEncryptionStates");

    private final InputObjectMapper inputObjectMapper = new DefaultInputObjectMapper();

    @Test
    void osUpdatePolicyInput_allAssignableDevicesWithEveryFilterField_boundToTheDeviceFilterCriteria() {
        // setup
        Map<String, Object> filter = Map.of(
                "statuses", List.of("MANAGED"),
                "connectivity", List.of("ONLINE"),
                "clientOutdated", true,
                "deviceTypes", List.of("SERVER"),
                "osTypes", List.of("WINDOWS"),
                "organizationIds", List.of("org-1"),
                "tagKeys", List.of("site"),
                "tagValues", List.of("kyiv"),
                "directorySources", List.of("MICROSOFT_365"),
                "userLinks", List.of("PRIMARY"));
        Map<String, Object> allAssignableDevices = Map.of("filter", filter, "search", "host");
        Map<String, Object> input = Map.of(
                "name", "Servers", "machineIds", List.of("machine-1"), "allAssignableDevices", allAssignableDevices);
        DeviceFilterCriteria expectedFilter = DeviceFilterCriteria.builder()
                .statuses(List.of(DeviceStatus.MANAGED))
                .connectivity(List.of(TelemetryStatus.ONLINE))
                .clientOutdated(true)
                .deviceTypes(List.of(DeviceType.SERVER))
                .osTypes(List.of(OsType.WINDOWS))
                .organizationIds(List.of("org-1"))
                .tagKeys(List.of("site"))
                .tagValues(List.of("kyiv"))
                .directorySources(List.of(DirectorySource.MICROSOFT_365))
                .userLinks(List.of(DirectoryUserLink.PRIMARY))
                .build();

        // execution
        OsUpdatePolicyInput osUpdatePolicyInput = inputObjectMapper.mapToJavaObject(input, OsUpdatePolicyInput.class);

        // verifications
        OsUpdatePolicyAllAssignableDevicesInput boundAllAssignableDevices = osUpdatePolicyInput.getAllAssignableDevices();
        assertThat(osUpdatePolicyInput.getMachineIds()).containsExactly("machine-1");
        assertThat(boundAllAssignableDevices.getSearch()).isEqualTo("host");
        assertThat(boundAllAssignableDevices.getFilter()).isEqualTo(expectedFilter);
    }

    @Test
    void osUpdatePolicyInput_allAssignableDevicesWithNoFilterAndNoSearch_boundAsAskedForWithNeither() {
        // setup
        Map<String, Object> allAssignableDevices = Map.of();
        Map<String, Object> input = Map.of(
                "name", "Servers", "machineIds", List.of(), "allAssignableDevices", allAssignableDevices);
        OsUpdatePolicyAllAssignableDevicesInput neitherFilterNorSearch = new OsUpdatePolicyAllAssignableDevicesInput();

        // execution
        OsUpdatePolicyInput osUpdatePolicyInput = inputObjectMapper.mapToJavaObject(input, OsUpdatePolicyInput.class);

        // verifications
        assertThat(osUpdatePolicyInput.getAllAssignableDevices()).isEqualTo(neitherFilterNorSearch);
    }

    @Test
    void osUpdatePolicyInput_noAllAssignableDevices_null() {
        // setup
        Map<String, Object> input = Map.of("name", "Servers", "machineIds", List.of("machine-1"));

        // execution
        OsUpdatePolicyInput osUpdatePolicyInput = inputObjectMapper.mapToJavaObject(input, OsUpdatePolicyInput.class);

        // verifications
        assertThat(osUpdatePolicyInput.getAllAssignableDevices()).isNull();
    }

    @Test
    void deviceFilterInput_everyFieldGraphQLDeviceMapperMaps_aPropertyOfTheDeviceFilterCriteria() throws IOException {
        // setup
        PropertyDescriptor[] propertyDescriptors = BeanUtils.getPropertyDescriptors(DeviceFilterCriteria.class);
        List<String> deviceFilterCriteriaProperties = Arrays.stream(propertyDescriptors)
                .map(PropertyDescriptor::getName)
                .toList();

        // execution
        List<String> deviceFilterInputFields = deviceFilterInputFields();

        // verifications
        assertThat(deviceFilterInputFields).contains("statuses", "organizationIds");
        assertThat(deviceFilterInputFields)
                .filteredOn(field -> !FIELDS_GRAPHQL_DEVICE_MAPPER_REFUSES.contains(field))
                .allSatisfy(field -> assertThat(deviceFilterCriteriaProperties).contains(field));
    }

    private static List<String> deviceFilterInputFields() throws IOException {
        TypeDefinitionRegistry schema = new TypeDefinitionRegistry();
        SchemaParser schemaParser = new SchemaParser();
        Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath:schema/*.graphqls");
        for (Resource file : files) {
            String content = file.getContentAsString(StandardCharsets.UTF_8);
            TypeDefinitionRegistry fileSchema = schemaParser.parse(content);
            schema.merge(fileSchema);
        }
        Optional<InputObjectTypeDefinition> deviceFilterInput =
                schema.getType("DeviceFilterInput", InputObjectTypeDefinition.class);
        Stream<InputValueDefinition> declared = deviceFilterInput.stream()
                .flatMap(type -> type.getInputValueDefinitions().stream());
        Stream<InputValueDefinition> extended = schema.inputObjectTypeExtensions()
                .getOrDefault("DeviceFilterInput", List.of()).stream()
                .map(InputObjectTypeExtensionDefinition::getInputValueDefinitions)
                .flatMap(List::stream);
        return Stream.concat(declared, extended).map(InputValueDefinition::getName).toList();
    }
}
