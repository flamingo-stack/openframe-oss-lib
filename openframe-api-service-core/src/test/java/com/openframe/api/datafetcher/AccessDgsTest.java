package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsQueryExecutor;
import com.netflix.graphql.dgs.springgraphql.autoconfig.DgsSpringGraphQLAutoConfiguration;
import com.openframe.api.config.DateScalarConfig;
import com.openframe.api.config.InstantScalarConfig;
import com.openframe.api.config.JsonScalarConfig;
import com.openframe.api.config.LongScalarConfig;
import com.openframe.api.dataloader.RoleHoldersDataLoader;
import com.openframe.api.dto.access.CreateRoleCommand;
import com.openframe.api.dto.access.RoleHolders;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.exception.GraphQLExceptionHandler;
import com.openframe.api.exception.GrantNotAllowedException;
import com.openframe.api.exception.LevelDependencyException;
import com.openframe.api.exception.RoleNotFoundException;
import com.openframe.api.security.GrantRefusal;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.security.GrantRules;
import com.openframe.api.service.access.AccessCatalogue;
import com.openframe.api.service.access.CustomerScopeService;
import com.openframe.api.service.access.RoleService;
import com.openframe.graphql.relay.RelayAutoConfiguration;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.Level;
import com.openframe.security.access.LevelDependencies;
import graphql.ExecutionResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The real access.graphqls through DGS: enums bind to the catalogue, levels list every area, errors carry codes. */
@SpringBootTest(classes = AccessDgsTest.AccessGraphQlApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "dgs.graphql.schema-locations=classpath:schema/shared.graphqls,classpath:schema/user.graphqls,classpath:schema/access.graphqls")
class AccessDgsTest {

    @Autowired private DgsQueryExecutor queryExecutor;

    @MockitoBean private RoleService roleService;
    @MockitoBean private GrantRules grantRules;
    @MockitoBean private CustomerScopeService customerScopeService;

    @Test
    void accessCatalogue_everyAreaOnceInItsGroup() {
        List<Map<String, Object>> groups = queryExecutor.executeAndExtractJsonPath(
                "{ accessCatalogue { groups { group areas { area order levels hiddenInEditor } } } }",
                "data.accessCatalogue.groups");
        List<String> areas = queryExecutor.executeAndExtractJsonPath(
                "{ accessCatalogue { groups { areas { area } } } }", "data.accessCatalogue.groups[*].areas[*].area");
        Integer dependencies = queryExecutor.executeAndExtractJsonPath(
                "{ accessCatalogue { dependencies { area } } }", "data.accessCatalogue.dependencies.length()");

        assertThat(groups).extracting(group -> group.get("group"))
                .containsExactly("DEVICES_AND_REMOTE", "AUTOMATION", "SERVICE_DESK", "COMPANY", "MINGO");
        assertThat(areas).containsExactlyElementsOf(Arrays.stream(Area.values()).map(Area::name).toList());
        assertThat(dependencies).isEqualTo(LevelDependencies.ALL.size());
    }

    @Test
    void accessCatalogue_permissionsListsEveryPermissionInCatalogueOrder() {
        List<String> permissions = queryExecutor.executeAndExtractJsonPath(
                "{ accessCatalogue { permissions } }", "data.accessCatalogue.permissions");

        assertThat(permissions).containsExactlyElementsOf(AccessCatalogue.permissions())
                .startsWith("DEVICES_VIEW", "DEVICES_MANAGE").endsWith("OWNERSHIP_TRANSFER")
                .contains("UNATTENDED_ACCESS_MANAGE", "AUDIT_LOG_VIEW")
                .doesNotContain("UNATTENDED_ACCESS_VIEW", "AUDIT_LOG_MANAGE");
    }

    @Test
    void accessCatalogue_unattendedAccessHasNoView_auditLogShownWithNoneAndView() {
        Map<String, Object> unattended = queryExecutor.executeAndExtractJsonPath(
                "{ accessCatalogue { groups { areas { area levels hiddenInEditor } } } }",
                "data.accessCatalogue.groups[0].areas[2]");
        List<Map<String, Object>> auditLog = queryExecutor.executeAndExtractJsonPath(
                "{ accessCatalogue { groups { areas { area levels hiddenInEditor } } } }",
                "data.accessCatalogue.groups[*].areas[?(@.area == 'AUDIT_LOG')]");
        List<Boolean> hidden = queryExecutor.executeAndExtractJsonPath(
                "{ accessCatalogue { groups { areas { hiddenInEditor } } } }",
                "data.accessCatalogue.groups[*].areas[*].hiddenInEditor");

        assertThat(unattended).containsEntry("area", "UNATTENDED_ACCESS")
                .containsEntry("levels", List.of("NONE", "MANAGE"));
        assertThat(auditLog).singleElement().satisfies(area -> assertThat(area)
                .containsEntry("levels", List.of("NONE", "VIEW"))
                .containsEntry("hiddenInEditor", false));
        assertThat(hidden).isNotEmpty().containsOnly(false);
    }

    @Test
    void roles_levelsListEveryArea_versionAndHolders() {
        RoleView helpdesk = RoleView.builder().id("r1").name("Helpdesk").levels(
                AccessLevels.of(Map.of(Area.TICKETS, Level.MANAGE))).version(7L).build();
        when(roleService.listRoles()).thenReturn(List.of(helpdesk));
        when(roleService.holdersOf(anyCollection())).thenReturn(Map.of("r1", new RoleHolders(2, 0, 1)));

        Map<String, Object> role = queryExecutor.executeAndExtractJsonPath(
                "{ roles { id name builtIn locked version levels { area level } holders { users invitations apiKeys } } }",
                "data.roles[0]");

        assertThat(role).containsEntry("id", "r1").containsEntry("version", 7).containsEntry("builtIn", false);
        List<Object> levels = List.copyOf((List<?>) role.get("levels"));
        assertThat(levels).hasSize(Area.values().length)
                .contains(Map.of("area", "TICKETS", "level", "MANAGE"), Map.of("area", "DEVICES", "level", "NONE"));
        assertThat(role.get("holders")).isEqualTo(Map.of("users", 2, "invitations", 0, "apiKeys", 1));
    }

    @Test
    void createRole_inputBindsToTheCatalogue() {
        when(roleService.createRole(any())).thenAnswer(invocation -> {
            CreateRoleCommand command = invocation.getArgument(0);
            return RoleView.builder().id("r2").name(command.name()).levels(command.levels()).build();
        });

        String id = queryExecutor.executeAndExtractJsonPath("""
                mutation { createRole(input: {name: "Helpdesk", template: "TECHNICIAN",
                  levels: [{area: TICKETS, level: MANAGE}, {area: DEVICES, level: VIEW}]}) { role { id } } }
                """, "data.createRole.role.id");

        ArgumentCaptor<CreateRoleCommand> command = ArgumentCaptor.forClass(CreateRoleCommand.class);
        verify(roleService).createRole(command.capture());
        assertThat(id).isEqualTo("r2");
        assertThat(command.getValue().template()).isEqualTo("TECHNICIAN");
        assertThat(command.getValue().levels()).isEqualTo(AccessLevels.of(Map.of(
                Area.TICKETS, Level.MANAGE, Area.DEVICES, Level.VIEW)));
    }

    @Test
    void createRole_unmetDependency_levelDependencyWithTheDependencies() {
        when(roleService.createRole(any())).thenThrow(new LevelDependencyException(
                LevelDependencies.unmet(AccessLevels.of(Map.of(Area.SCRIPT_RUNS, Level.MANAGE)))));

        ExecutionResult result = queryExecutor.execute("""
                mutation { createRole(input: {name: "x", levels: [{area: SCRIPT_RUNS, level: MANAGE}]}) { role { id } } }
                """);

        Map<String, Object> extensions = result.getErrors().getFirst().getExtensions();
        assertThat(extensions).containsEntry("code", "LEVEL_DEPENDENCY");
        assertThat(extensions.get("dependencies")).isEqualTo(List.of(Map.of("area", "SCRIPT_RUNS", "level", "MANAGE",
                "requiredArea", "DEVICES", "requiredLevel", "VIEW")));
    }

    @Test
    void role_unknownId_roleNotFound() {
        when(roleService.requireRole("nope")).thenThrow(new RoleNotFoundException("nope"));

        ExecutionResult result = queryExecutor.execute("{ role(id: \"nope\") { id } }");

        assertThat(result.getErrors().getFirst().getExtensions()).containsEntry("code", "ROLE_NOT_FOUND");
    }

    @Test
    void grantRefusal_grantNotAllowedWithTheReason() {
        when(roleService.createRole(any())).thenThrow(new GrantNotAllowedException(GrantRefusal.ROLE_ABOVE_YOURS));

        ExecutionResult result = queryExecutor.execute("""
                mutation { createRole(input: {name: "x", levels: []}) { role { id } } }
                """);

        assertThat(result.getErrors().getFirst().getExtensions()).containsEntry("code", "GRANT_NOT_ALLOWED")
                .containsEntry("reason", "ROLE_ABOVE_YOURS").containsKey("timestamp");
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({GraphQlAutoConfiguration.class, DgsSpringGraphQLAutoConfiguration.class,
            RelayAutoConfiguration.class})
    @Import({AccessDataFetcher.class, RoleHoldersDataLoader.class, GraphQLAccessMapper.class, GraphQLExceptionHandler.class,
            InstantScalarConfig.class, DateScalarConfig.class, LongScalarConfig.class, JsonScalarConfig.class})
    static class AccessGraphQlApp {
    }
}
