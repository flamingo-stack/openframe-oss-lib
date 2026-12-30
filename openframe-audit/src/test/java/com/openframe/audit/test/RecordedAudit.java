package com.openframe.audit.test;

import com.openframe.audit.AuditAspect;
import com.openframe.audit.AuditEventWriter;
import com.openframe.audit.AuditExpressions;
import com.openframe.audit.AuditOutcomeResolver;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.ExceptionHandlerStatuses;
import com.openframe.audit.targets.AuditTargetRegistry;
import com.openframe.audit.targets.AuditTargetRepository;
import com.openframe.audit.targets.AuditTargetProvider;
import com.openframe.data.document.audit.AuditEvent;
import com.openframe.data.mapper.AuditEventMapperImpl;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.data.service.AuditClock;
import com.openframe.data.service.AuditDocumentConverter;
import com.openframe.data.service.AuditTenantResolver;
import com.openframe.graphql.relay.RelayIdCodec;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import tools.jackson.databind.json.JsonMapper;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The real audit of a service that serves one tenant. Its events are kept in {@link #events()} instead of being sent
 * to Kafka; the names of people, devices and API keys are not looked up.
 */
public final class RecordedAudit {

    private final List<AuditEvent> events = new CopyOnWriteArrayList<>();
    private final AuditRecorder recorder;
    private final AuditedMethodRunner runner;

    /**
     * @param mongoTemplate     where the targets are read from
     * @param exceptionHandlers the {@code @ControllerAdvice} classes that give exceptions their status
     */
    public RecordedAudit(String tenantId, MongoTemplate mongoTemplate, List<AuditTargetProvider> targets,
                         Class<?>... exceptionHandlers) {
        AuditTargetRegistry registry = new AuditTargetRegistry(targets);
        AuditTenantResolver tenantResolver = new AuditTenantResolver(() -> tenantId, "", true);
        AuditDocumentConverter documentConverter = new AuditDocumentConverter(mongoTemplate.getConverter());
        AuditTargetRepository targetRepository =
                new AuditTargetRepository(mongoTemplate, registry, tenantResolver, documentConverter);
        AuditOutcomeResolver outcomeResolver = new AuditOutcomeResolver(List.of(), statusesOf(exceptionHandlers),
                JsonMapper.builder().build());
        AuditClock clock = new AuditClock();
        AuditEventWriter writer = new AuditEventWriter(events::add, mock(UserRepository.class),
                targetRepository, tenantResolver, registry, new AuditEventMapperImpl(), clock);
        recorder = new AuditRecorder(mock(ApiKeyRepository.class), tenantResolver, outcomeResolver, writer, clock, true);
        runner = new AuditedMethodRunner(registry, targetRepository, outcomeResolver, recorder, writer,
                documentConverter, true);
    }

    /** The audit of a test without a database: no target is found, so an event has only what its call gives. */
    public static RecordedAudit withoutRecords(Class<?>... exceptionHandlers) {
        MongoTemplate empty = mock(MongoTemplate.class);
        when(empty.getConverter())
                .thenReturn(new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, new MongoMappingContext()));
        return new RecordedAudit("tenant-1", empty, List.of(), exceptionHandlers);
    }

    private static ExceptionHandlerStatuses statusesOf(Class<?>... exceptionHandlers) {
        StaticApplicationContext context = new StaticApplicationContext();
        Arrays.stream(exceptionHandlers)
                .forEach(handler -> context.registerSingleton(handler.getSimpleName(), handler));
        ExceptionHandlerStatuses statuses = new ExceptionHandlerStatuses(context);
        statuses.afterSingletonsInstantiated();
        return statuses;
    }

    /** The bean as the running service has it: a call of an {@code @Audited} method stores its event. */
    public <T> T audited(T bean) {
        AspectJProxyFactory factory = new AspectJProxyFactory(bean);
        factory.setProxyTargetClass(true);
        factory.addAspect(new AuditAspect(runner, new AuditExpressions(new RelayIdCodec())));
        return factory.getProxy();
    }

    public AuditedMethodRunner runner() {
        return runner;
    }

    public AuditRecorder recorder() {
        return recorder;
    }

    public List<AuditEvent> events() {
        return List.copyOf(events);
    }
}
