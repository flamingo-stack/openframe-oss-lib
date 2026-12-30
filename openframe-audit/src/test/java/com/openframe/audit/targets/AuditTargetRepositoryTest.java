package com.openframe.audit.targets;

import com.mongodb.ReadPreference;
import com.openframe.data.document.audit.AuditTargetType;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.command.CommandExecution;
import com.openframe.data.document.rmm.script.ScriptExecution;
import com.openframe.data.service.AuditDocumentConverter;
import com.openframe.data.service.AuditTenantResolver;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.data.mongodb.core.query.Criteria.where;

@ExtendWith(MockitoExtension.class)
class AuditTargetRepositoryTest {

    private static final String EXECUTION_ID = "execution-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String RULE_ID = "rule-2";
    private static final AuditTarget<ScriptExecution> SCRIPT_EXECUTIONS =
            AuditTarget.of(AuditTargetType.EXECUTION, ScriptExecution.class, ScriptExecution::getExecutionId);
    private static final AuditTarget<CommandExecution> COMMAND_EXECUTIONS =
            AuditTarget.of(AuditTargetType.EXECUTION, CommandExecution.class, CommandExecution::getExecutionId);
    private static final AuditTarget<Machine> DEVICES =
            AuditTarget.of(AuditTargetType.DEVICE, Machine.class, Machine::getHostname).withIdField("machineId");
    private static final AuditTarget<Rule> POLICY_RULES = AuditTarget.embedded(AuditTargetType.BASE_AI_RULE,
            Rule.class, new AuditTarget.Container<>(Policy.class, "rules", Policy::rules, Rule::id), Rule::key);
    private static final String CHAT_ID = "chat-1";
    private static final String TICKET_ID = "ticket-1";
    private static final AuditTarget<Ticket> TICKETS = AuditTarget.of(AuditTargetType.TICKET, Ticket.class, Ticket::id)
            .withOrganizationId(Ticket::organizationId)
            .withDeviceId(Ticket::deviceId);
    private static final AuditTarget<Chat> CHATS = AuditTarget.of(AuditTargetType.DIALOG, Chat.class, Chat::id)
            .withOrganizationId(Chat::organizationId)
            .withDeviceId(Chat::deviceId)
            .withTicketId(Chat::ticketId);
    private static final String ENDPOINT_ID = "endpoint-1";
    private static final AuditTarget<Endpoint> ENDPOINTS =
            AuditTarget.of(AuditTargetType.WEBHOOK_ENDPOINT, Endpoint.class, Endpoint::url)
                    .withTenantId(Endpoint::tenantId);

    @Mock private MongoTemplate mongoTemplate;
    @Mock private AuditTargetRegistry targets;
    @Mock private AuditTenantResolver tenantResolver;
    @Mock private AuditDocumentConverter documentConverter;
    @Captor private ArgumentCaptor<Query> queryCaptor;

    @InjectMocks private AuditTargetRepository repository;

    @Test
    void load_firstCandidateFound_returnsItWithoutReadingTheNext() {
        ScriptExecution execution = ScriptExecution.builder().id(EXECUTION_ID).build();
        when(mongoTemplate.findOne(query("_id", EXECUTION_ID), ScriptExecution.class)).thenReturn(execution);

        assertThat(repository.load(List.of(SCRIPT_EXECUTIONS, COMMAND_EXECUTIONS), EXECUTION_ID))
                .contains(new LoadedTarget(SCRIPT_EXECUTIONS, execution, null));
        verify(mongoTemplate, never()).findOne(query("_id", EXECUTION_ID), CommandExecution.class);
    }

    @Test
    void load_firstCandidateMissing_returnsTheNextCandidateFound() {
        CommandExecution execution = CommandExecution.builder().id(EXECUTION_ID).build();
        when(mongoTemplate.findOne(query("_id", EXECUTION_ID), ScriptExecution.class)).thenReturn(null);
        when(mongoTemplate.findOne(query("_id", EXECUTION_ID), CommandExecution.class)).thenReturn(execution);

        assertThat(repository.load(List.of(SCRIPT_EXECUTIONS, COMMAND_EXECUTIONS), EXECUTION_ID))
                .contains(new LoadedTarget(COMMAND_EXECUTIONS, execution, null));
    }

    @Test
    void load_recordMissing_returnsEmpty() {
        when(mongoTemplate.findOne(query("_id", EXECUTION_ID), ScriptExecution.class)).thenReturn(null);

        assertThat(repository.load(List.of(SCRIPT_EXECUTIONS), EXECUTION_ID)).isEmpty();
    }

    @Test
    void load_typeWithoutLoader_returnsEmpty() {
        assertThat(repository.load(List.of(), EXECUTION_ID)).isEmpty();
    }

    @Test
    void load_targetKeyedByDeclaredField_readsThatFieldOnThePrimary() {
        repository.load(List.of(DEVICES), MACHINE_ID);

        verify(mongoTemplate).findOne(queryCaptor.capture(), eq(Machine.class));
        assertThat(queryCaptor.getValue())
                .extracting(Query::getQueryObject, Query::getReadPreference)
                .containsExactly(new Document("machineId", MACHINE_ID), ReadPreference.primary());
    }

    @Test
    void load_embeddedTarget_returnsTheElementWithThatIdFromItsParent() {
        Rule wanted = new Rule(RULE_ID, "allow-ls");
        when(mongoTemplate.findOne(query("rules.id", RULE_ID), Policy.class))
                .thenReturn(new Policy(List.of(new Rule("rule-1", "block-rm"), wanted)));

        assertThat(repository.load(List.of(POLICY_RULES), RULE_ID)).contains(new LoadedTarget(POLICY_RULES, wanted, null));
    }

    @Test
    void load_embeddedTarget_readsItsParentByTheElementIdOnThePrimary() {
        repository.load(List.of(POLICY_RULES), RULE_ID);

        verify(mongoTemplate).findOne(queryCaptor.capture(), eq(Policy.class));
        assertThat(queryCaptor.getValue())
                .extracting(Query::getQueryObject, Query::getReadPreference)
                .containsExactly(new Document("rules.id", RULE_ID), ReadPreference.primary());
    }

    @Test
    void load_embeddedTargetWithoutParent_returnsEmpty() {
        when(mongoTemplate.findOne(query("rules.id", RULE_ID), Policy.class)).thenReturn(null);

        assertThat(repository.load(List.of(POLICY_RULES), RULE_ID)).isEmpty();
    }

    @Test
    void load_chatWithoutDevice_takesOnlyTheMissingDeviceFromItsTicket() {
        storedChat(new Chat(CHAT_ID, "org-1", null, TICKET_ID));
        when(targets.find(AuditTargetType.TICKET)).thenReturn(List.of(TICKETS));
        when(mongoTemplate.findOne(query("_id", TICKET_ID), Ticket.class))
                .thenReturn(new Ticket(TICKET_ID, "org-2", "machine-2"));

        assertThat(repository.load(List.of(CHATS), CHAT_ID)).get()
                .returns("org-1", LoadedTarget::organizationId)
                .returns("machine-2", LoadedTarget::deviceId);
    }

    @Test
    void load_chatWithOrganizationAndDevice_readsNoTicket() {
        storedChat(new Chat(CHAT_ID, "org-1", "machine-1", TICKET_ID));

        repository.load(List.of(CHATS), CHAT_ID);

        verifyNoInteractions(targets);
    }

    @Test
    void load_chatWithoutTicketId_readsNoTicket() {
        storedChat(new Chat(CHAT_ID, null, null, null));

        repository.load(List.of(CHATS), CHAT_ID);

        verifyNoInteractions(targets);
    }

    @Test
    void load_serviceOfOneTenantRecordOfAnotherTenant_returnsEmpty() {
        when(tenantResolver.isolatedTenantId()).thenReturn("tenant-a");
        storedEndpoint(new Endpoint(ENDPOINT_ID, "https://b.example/hook", "tenant-b"));

        assertThat(repository.load(List.of(ENDPOINTS), ENDPOINT_ID)).isEmpty();
    }

    @Test
    void load_serviceOfOneTenantItsOwnRecord_returnsIt() {
        when(tenantResolver.isolatedTenantId()).thenReturn("tenant-a");
        Endpoint own = new Endpoint(ENDPOINT_ID, "https://a.example/hook", "tenant-a");
        storedEndpoint(own);

        assertThat(repository.load(List.of(ENDPOINTS), ENDPOINT_ID)).contains(new LoadedTarget(ENDPOINTS, own, null));
    }

    @Test
    void load_serviceOfOneTenantRecordWithoutATenant_returnsIt() {
        when(tenantResolver.isolatedTenantId()).thenReturn("tenant-a");
        Endpoint unowned = new Endpoint(ENDPOINT_ID, "https://a.example/hook", null);
        storedEndpoint(unowned);

        assertThat(repository.load(List.of(ENDPOINTS), ENDPOINT_ID))
                .contains(new LoadedTarget(ENDPOINTS, unowned, null));
    }

    @Test
    void load_serviceOfManyTenants_returnsTheRecordOfAnyTenant() {
        Endpoint endpoint = new Endpoint(ENDPOINT_ID, "https://b.example/hook", "tenant-b");
        storedEndpoint(endpoint);

        assertThat(repository.load(List.of(ENDPOINTS), ENDPOINT_ID))
                .contains(new LoadedTarget(ENDPOINTS, endpoint, null));
    }

    @Test
    void loadAll_severalDevices_readsThemInOneCallOnThePrimary() {
        // setup
        Machine laptop = device("machine-1");
        Machine server = device("machine-2");
        Set<String> machineIds = Set.of("machine-1", "machine-2");
        when(targets.find(AuditTargetType.DEVICE)).thenReturn(List.of(DEVICES));
        when(mongoTemplate.find(queryCaptor.capture(), eq(Machine.class))).thenReturn(List.of(laptop, server));
        when(documentConverter.toDocument(laptop)).thenReturn(new Document("machineId", "machine-1"));
        when(documentConverter.toDocument(server)).thenReturn(new Document("machineId", "machine-2"));

        // execution
        Map<String, LoadedTarget> loaded = repository.loadAll(AuditTargetType.DEVICE, machineIds);

        // verifications
        assertThat(loaded).containsOnly(
                entry("machine-1", new LoadedTarget(DEVICES, laptop, null)),
                entry("machine-2", new LoadedTarget(DEVICES, server, null)));
        assertThat(queryCaptor.getValue())
                .extracting(Query::getQueryObject, Query::getReadPreference)
                .containsExactly(new Document("machineId", new Document("$in", machineIds)), ReadPreference.primary());
    }

    @Test
    void loadAll_recordsKeyedByMongoId_returnsThemByTheTextOfThatId() {
        // setup
        String executionId = "65f0c1d2e3f4a5b6c7d8e9f0";
        ScriptExecution execution = ScriptExecution.builder().id(executionId).build();
        when(targets.find(AuditTargetType.EXECUTION)).thenReturn(List.of(SCRIPT_EXECUTIONS));
        when(mongoTemplate.find(any(Query.class), eq(ScriptExecution.class))).thenReturn(List.of(execution));
        when(documentConverter.toDocument(execution)).thenReturn(new Document("_id", new ObjectId(executionId)));

        // execution
        Map<String, LoadedTarget> loaded =
                repository.loadAll(AuditTargetType.EXECUTION, Set.of(executionId, EXECUTION_ID));

        // verifications
        assertThat(loaded).containsOnly(entry(executionId, new LoadedTarget(SCRIPT_EXECUTIONS, execution, null)));
    }

    @Test
    void loadAll_serviceOfOneTenant_leavesOutTheRecordOfAnotherTenant() {
        // setup
        Endpoint own = new Endpoint(ENDPOINT_ID, "https://a.example/hook", "tenant-a");
        Endpoint foreign = new Endpoint("endpoint-2", "https://b.example/hook", "tenant-b");
        Set<String> endpointIds = Set.of(ENDPOINT_ID, "endpoint-2");
        when(tenantResolver.isolatedTenantId()).thenReturn("tenant-a");
        when(targets.find(AuditTargetType.WEBHOOK_ENDPOINT)).thenReturn(List.of(ENDPOINTS));
        when(mongoTemplate.find(any(Query.class), eq(Endpoint.class))).thenReturn(List.of(own, foreign));
        when(documentConverter.toDocument(own)).thenReturn(new Document("_id", ENDPOINT_ID));

        // execution
        Map<String, LoadedTarget> loaded = repository.loadAll(AuditTargetType.WEBHOOK_ENDPOINT, endpointIds);

        // verifications
        assertThat(loaded).containsOnly(entry(ENDPOINT_ID, new LoadedTarget(ENDPOINTS, own, null)));
    }

    @Test
    void loadAll_embeddedTarget_throwsInsteadOfFindingNothing() {
        when(targets.find(AuditTargetType.BASE_AI_RULE)).thenReturn(List.of(POLICY_RULES));

        assertThatThrownBy(() -> repository.loadAll(AuditTargetType.BASE_AI_RULE, Set.of("rule-1", RULE_ID)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("BASE_AI_RULE is part of another record, load it alone");
    }

    private static Machine device(String machineId) {
        Machine machine = new Machine();
        machine.setMachineId(machineId);
        return machine;
    }

    private void storedEndpoint(Endpoint endpoint) {
        when(mongoTemplate.findOne(query("_id", ENDPOINT_ID), Endpoint.class)).thenReturn(endpoint);
    }

    private void storedChat(Chat chat) {
        when(mongoTemplate.findOne(query("_id", CHAT_ID), Chat.class)).thenReturn(chat);
    }

    private static Query query(String field, String id) {
        return Query.query(where(field).is(id));
    }

    private record Endpoint(String id, String url, String tenantId) {
    }

    private record Policy(List<Rule> rules) {
    }

    private record Rule(String id, String key) {
    }

    private record Chat(String id, String organizationId, String deviceId, String ticketId) {
    }

    private record Ticket(String id, String organizationId, String deviceId) {
    }
}
