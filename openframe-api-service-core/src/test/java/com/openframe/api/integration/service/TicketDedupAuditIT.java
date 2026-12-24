package com.openframe.api.integration.service;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.openframe.api.dto.ticket.CreateTicketInput;
import com.openframe.api.dto.ticket.TicketCreation;
import com.openframe.api.service.ApiAudit;
import com.openframe.api.service.AssignmentService;
import com.openframe.api.service.device.ClientOwnerScopeResolver;
import com.openframe.api.service.ticket.SignInMark;
import com.openframe.api.service.ticket.TicketDedupService;
import com.openframe.api.service.ticket.TicketIdsForFilter;
import com.openframe.api.service.ticket.TicketLifecycleService;
import com.openframe.api.service.ticket.TicketNoteService;
import com.openframe.api.service.ticket.TicketNumberService;
import com.openframe.api.service.ticket.TicketQueryFilterMapper;
import com.openframe.api.service.ticket.TicketRequesters;
import com.openframe.api.service.ticket.TicketResolverStamp;
import com.openframe.api.service.ticket.TicketService;
import com.openframe.api.service.ticket.TicketTagService;
import com.openframe.audit.targets.OssAuditTargets;
import com.openframe.audit.test.RecordedAudit;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.mongo.TenantAwareMongoTemplate;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.data.repository.ticket.TicketRepositoryOperationsImpl;
import com.openframe.data.repository.tool.IntegratedToolRepository;
import com.openframe.data.repository.tool.ToolConnectionRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.mapping.callback.EntityCallbacks;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.IndexResolver;
import org.springframework.data.mongodb.core.mapping.event.BeforeConvertCallback;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;
import org.springframework.data.repository.core.support.RepositoryComposition.RepositoryFragments;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Two identical alerts at once: the unique index on the open key lets one create through. */
@Tag("integration")
@EnabledIfSystemProperty(named = "integration.tests", matches = "true")
class TicketDedupAuditIT {

    private static final String DATABASE = "ticket_dedup_audit_it_" + new ObjectId().toHexString();
    private static final String TENANT = "tenant-1";
    private static final String KEY = "s1:alert-7";

    private static MongoDBContainer container;
    private static MongoClient client;
    private static TenantAwareMongoTemplate mongoTemplate;

    private final AuthPrincipal admin = AuthPrincipal.builder().id("admin-1").actorType(ActorType.ADMIN).build();

    private RecordedAudit audit;
    private TicketDedupService service;

    @BeforeAll
    static void startMongo() {
        String uri = System.getProperty("mongo.external.uri");
        if (uri == null) {
            container = new MongoDBContainer(DockerImageName.parse("mongo:7"));
            container.start();
            uri = container.getConnectionString();
        }
        client = MongoClients.create(uri);
        SimpleMongoClientDatabaseFactory database = new SimpleMongoClientDatabaseFactory(client, DATABASE);
        mongoTemplate = new TenantAwareMongoTemplate(database, new MongoTemplate(database).getConverter(), () -> TENANT);
        // The running service has a listener that puts its tenant on each new record.
        mongoTemplate.setEntityCallbacks(EntityCallbacks.create((BeforeConvertCallback<Ticket>) (ticket, _) -> {
            ticket.setTenantId(TENANT);
            return ticket;
        }));
        IndexOperations indexes = mongoTemplate.indexOps(Ticket.class);
        IndexResolver.create(mongoTemplate.getConverter().getMappingContext())
                .resolveIndexFor(Ticket.class).forEach(indexes::createIndex);
    }

    @AfterAll
    static void stopMongo() {
        if (client != null) {
            client.getDatabase(DATABASE).drop();
            client.close();
        }
        if (container != null) {
            container.stop();
        }
    }

    @BeforeEach
    void setUp() {
        audit = new RecordedAudit(TENANT, mongoTemplate, List.of(new OssAuditTargets()));
        TicketRepository ticketRepository = ticketRepository();
        TicketService ticketService = audit.audited(ticketService(ticketRepository));
        service = new TicketDedupService(ticketService, ticketRepository, mock(TicketNoteService.class), audit.runner());
    }

    @Test
    void twoIdenticalAlertsAtOnce_oneTicketAndOneCreateEventWithoutAFailure() {
        // execution
        CompletableFuture<TicketCreation> first = CompletableFuture.supplyAsync(this::sendAlert);
        CompletableFuture<TicketCreation> second = CompletableFuture.supplyAsync(this::sendAlert);
        List<TicketCreation> results = List.of(first.orTimeout(30, TimeUnit.SECONDS).join(),
                second.orTimeout(30, TimeUnit.SECONDS).join());

        // verifications
        assertThat(results).extracting(TicketCreation::created).containsExactlyInAnyOrder(true, false);
        List<Ticket> stored = mongoTemplate.findAll(Ticket.class);
        assertThat(stored).singleElement().returns(1, Ticket::getRepeatCount);
        assertThat(audit.events()).singleElement()
                .extracting(AuditEvent::getAction, AuditEvent::getOutcome, AuditEvent::getTargetId)
                .containsExactly("ticket.create", AuditOutcome.SUCCESS, stored.getFirst().getId());
    }

    private TicketCreation sendAlert() {
        return service.createOrRepeat(admin,
                CreateTicketInput.builder().title("Disk failing").description("SMART errors").dedupKey(KEY).build());
    }

    @SuppressWarnings("unchecked")
    private static TicketRepository ticketRepository() {
        TicketRepositoryOperationsImpl operations = new TicketRepositoryOperationsImpl(mongoTemplate,
                mock(ObjectProvider.class), mock(ObjectProvider.class));
        return new MongoRepositoryFactory(mongoTemplate)
                .getRepository(TicketRepository.class, RepositoryFragments.just(operations));
    }

    // The ticket number is taken after the open ticket was looked up, so both alerts wait there for each other.
    private TicketService ticketService(TicketRepository ticketRepository) {
        CyclicBarrier bothMissedTheOpenTicket = new CyclicBarrier(2);
        AtomicInteger number = new AtomicInteger();
        TicketNumberService numbers = mock(TicketNumberService.class);
        when(numbers.getNextTicketNumber()).thenAnswer(_ -> {
            bothMissedTheOpenTicket.await(20, TimeUnit.SECONDS);
            return number.incrementAndGet();
        });
        TicketLifecycleService lifecycle = mock(TicketLifecycleService.class);
        doAnswer(call -> {
            call.<Ticket>getArgument(0).setStatusKind(TicketStatusKind.CUSTOM);
            return null;
        }).when(lifecycle).applyManualInitialStatus(any(), any());
        return new TicketService(ticketRepository, numbers, mock(TicketTagService.class), mock(TicketIdsForFilter.class),
                mock(TicketQueryFilterMapper.class), mock(MachineRepository.class), mock(OrganizationRepository.class),
                mock(UserRepository.class), mock(AssignmentService.class), lifecycle, mock(TicketResolverStamp.class),
                mock(ClientOwnerScopeResolver.class), List.of(), new ApiAudit(audit.runner(), audit.recorder(),
                        mock(IntegratedToolRepository.class), mock(ToolConnectionRepository.class),
                        mock(MachineRepository.class)),
                mock(TicketRequesters.class), mock(SignInMark.class));
    }
}
