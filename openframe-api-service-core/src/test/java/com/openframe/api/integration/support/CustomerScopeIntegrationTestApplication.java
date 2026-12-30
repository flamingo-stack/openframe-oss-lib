package com.openframe.api.integration.support;

import com.openframe.access.SecurityContextCustomerScope;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.mapper.LogDetailsMapperImpl;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.LokiLogDetailsService;
import com.openframe.api.service.ticket.TicketStatusService;
import com.openframe.api.service.ticket.TicketTransitionPolicyValidator;
import com.openframe.data.config.ClientVersionThreshold;
import com.openframe.data.config.TenantIsolationAutoConfiguration;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.loki.toolevent.LokiLogEventRepository;
import com.openframe.data.mongo.CustomerScopeProvider;
import com.openframe.data.repository.assignment.CustomItemAssignmentRepositoryImpl;
import com.openframe.data.repository.device.CustomMachineRepositoryImpl;
import com.openframe.data.repository.knowledgebase.CustomKnowledgeBaseItemRepositoryImpl;
import com.openframe.data.repository.organization.CustomOrganizationRepositoryImpl;
import com.openframe.data.repository.ticket.TicketRepositoryOperationsImpl;
import com.openframe.data.service.TenantIdProvider;
import org.mockito.Mockito;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoRepositoriesAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

import java.util.EnumSet;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * Test context for writes and reads that must respect the customer scope of a person limited to some customers:
 * the tenant-aware template with the access module's customer filter, the repositories behind links, ticket
 * statuses and log events' devices, and the services under test, against a real MongoDB.
 */
@SpringBootConfiguration
@ImportAutoConfiguration({
        MongoAutoConfiguration.class,
        DataMongoAutoConfiguration.class,
        DataMongoRepositoriesAutoConfiguration.class,
        JacksonAutoConfiguration.class
})
@EnableMongoRepositories(
        basePackages = "com.openframe.data.repository",
        includeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = {
                ".*\\.ItemAssignmentRepository",
                ".*\\.MachineRepository",
                ".*\\.OrganizationRepository",
                ".*\\.TicketRepository",
                ".*\\.TicketStatusDefinitionRepository",
                ".*\\.KnowledgeBaseItemRepository"
        }))
@Import({
        TenantIsolationAutoConfiguration.class,
        ClientVersionThreshold.class,
        CustomItemAssignmentRepositoryImpl.class,
        CustomMachineRepositoryImpl.class,
        CustomOrganizationRepositoryImpl.class,
        CustomKnowledgeBaseItemRepositoryImpl.class,
        TicketRepositoryOperationsImpl.class,
        AssignmentService.class,
        TicketStatusService.class,
        LokiLogDetailsService.class,
        LogDetailsMapperImpl.class
})
public class CustomerScopeIntegrationTestApplication {

    public static final String TENANT_ID = "tenant-a";

    @Bean
    TenantIdProvider tenantIdProvider() {
        return () -> TENANT_ID;
    }

    /** The access module's filter, as in {@code openframe.access.mode=enforce}. */
    @Bean
    CustomerScopeProvider customerScopeProvider() {
        return new SecurityContextCustomerScope(SecurityContextCustomerScope.MissingCaller.LOG);
    }

    /** Runs the audited action without recording anything. */
    @Bean
    @SuppressWarnings("unchecked")
    ApiAudit apiAudit() {
        ApiAudit audit = Mockito.mock(ApiAudit.class);
        Mockito.when(audit.assignItem(any(), anyString(), any(), anyString(), any(), any()))
                .thenAnswer(call -> ((Supplier<Object>) call.getArgument(5)).get());
        Mockito.doAnswer(call -> {
            ((Runnable) call.getArgument(5)).run();
            return null;
        }).when(audit).unassignItem(any(), anyString(), any(), anyString(), any(), any());
        return audit;
    }

    /** The events a test stubs; Loki itself is not needed to decide who may open one. */
    @Bean
    LokiLogEventRepository lokiLogEventRepository() {
        return Mockito.mock(LokiLogEventRepository.class);
    }

    @Bean
    TicketTransitionPolicyValidator ticketTransitionPolicyValidator() {
        TicketTransitionPolicyValidator validator = Mockito.mock(TicketTransitionPolicyValidator.class);
        Mockito.when(validator.allowedKinds(any())).thenReturn(EnumSet.allOf(TicketStatusKind.class));
        return validator;
    }
}
