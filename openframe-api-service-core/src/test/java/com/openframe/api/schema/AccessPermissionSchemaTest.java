package com.openframe.api.schema;

import com.openframe.api.service.access.AccessCatalogue;
import com.openframe.security.access.Permissions;
import graphql.language.EnumTypeDefinition;
import graphql.language.EnumValueDefinition;
import graphql.language.FieldDefinition;
import graphql.language.ListType;
import graphql.language.NonNullType;
import graphql.language.ObjectTypeDefinition;
import graphql.language.TypeName;
import graphql.schema.idl.SchemaParser;
import graphql.schema.idl.TypeDefinitionRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The GraphQL enum the frontend generates its permission constants from follows the Java catalogue exactly. */
class AccessPermissionSchemaTest {

    private static TypeDefinitionRegistry registry;

    @BeforeAll
    static void parseSchema() throws Exception {
        try (InputStream in = AccessPermissionSchemaTest.class.getClassLoader()
                .getResourceAsStream("schema/access.graphqls")) {
            registry = new SchemaParser().parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void accessPermission_valuesAreTheCataloguePermissionsInOrder() {
        // execution
        List<String> values = enumValues();

        // verifications
        assertThat(values).containsExactlyElementsOf(AccessCatalogue.permissions());
    }

    @Test
    void accessPermission_valuesAreExactlyThePermissionConstants() throws IllegalAccessException {
        // setup
        List<String> constants = new ArrayList<>();
        for (Field field : Permissions.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
                constants.add((String) field.get(null));
            }
        }

        // execution
        List<String> values = enumValues();

        // verifications
        assertThat(values).containsExactlyInAnyOrderElementsOf(constants);
    }

    @Test
    void accessCatalogue_permissionsIsANonNullListOfNonNullAccessPermission() {
        // execution
        FieldDefinition permissions = registry.getType("AccessCatalogue", ObjectTypeDefinition.class).orElseThrow()
                .getFieldDefinitions().stream()
                .filter(field -> field.getName().equals("permissions"))
                .findFirst().orElseThrow();

        // verifications
        assertThat(permissions.getType()).isInstanceOf(NonNullType.class);
        ListType list = (ListType) ((NonNullType) permissions.getType()).getType();
        NonNullType item = (NonNullType) list.getType();
        assertThat(((TypeName) item.getType()).getName()).isEqualTo("AccessPermission");
    }

    private static List<String> enumValues() {
        return registry.getType("AccessPermission", EnumTypeDefinition.class).orElseThrow()
                .getEnumValueDefinitions().stream()
                .map(EnumValueDefinition::getName)
                .toList();
    }
}
