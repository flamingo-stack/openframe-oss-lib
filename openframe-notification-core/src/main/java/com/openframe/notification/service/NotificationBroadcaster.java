package com.openframe.notification.service;

import com.openframe.data.document.notification.Notification;
import com.openframe.data.document.notification.NotificationCategory;
import com.openframe.data.document.notification.NotificationReadState;
import com.openframe.data.document.notification.NotificationSettingGroup;
import com.openframe.data.document.notification.NotificationSettings;
import com.openframe.data.document.notification.ReadStatus;
import com.openframe.data.document.notification.RecipientType;
import com.openframe.data.nats.publisher.NotificationNatsPublisher;
import com.openframe.notification.spec.AudienceResolver;
import com.openframe.notification.spec.NotificationEntityRef;
import com.openframe.notification.spec.Recipients;
import com.openframe.data.repository.notification.NotificationRepository;
import com.openframe.data.repository.notification.NotificationSettingsRepository;
import com.openframe.notification.readstate.NotificationReadStateService;
import com.openframe.publishing.transaction.MongoTransactionRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;

import static com.openframe.data.document.notification.NotificationSettingsPolicy.isEnabledFor;
import static java.util.stream.Collectors.toSet;
import static org.springframework.transaction.event.TransactionPhase.AFTER_COMMIT;

/** Stores inbox notifications and sends them to their eligible recipients. */
@Service
@Import(NotificationTransactionEventListenerFactory.class)
@RequiredArgsConstructor
@Slf4j
public class NotificationBroadcaster {

    private final NotificationRepository notificationRepository;
    private final NotificationReadStateService readStateService;
    private final Optional<NotificationNatsPublisher> natsPublisher;
    private final NotificationChannelDispatcher channelDispatcher;
    private final AudienceResolver audienceResolver;
    private final NotificationSettingsRepository settingsRepository;
    private final NotificationDocumentMapper documentMapper;
    private final ApplicationEventPublisher events;

    @Value("${openframe.features.notifications.enabled:false}")
    private boolean notificationsEnabled;

    public Notification broadcast(NotificationCommand command) {
        return resolveRecipients(command, this::withoutOptedOutSafely)
                .map(recipients -> storeAndDispatch(command, recipients))
                .orElse(null);
    }

    /** Persists inbox data with its originating write and dispatches to clients only after commit. */
    public void broadcastInTransaction(NotificationCommand command) {
        MongoTransactionRunner.requireActiveTransaction();
        resolveRecipients(command, this::withoutOptedOut)
                .ifPresent(recipients -> storeAndPublish(command, recipients));
    }

    private Optional<Recipients> resolveRecipients(NotificationCommand command,
            BiFunction<Set<String>, NotificationCommand, Set<String>> filterSettings) {
        if (!notificationsEnabled) {
            log.debug("Notifications feature disabled — broadcast skipped (no persistence, no NATS publish)");
            return Optional.empty();
        }

        Recipients audience = audienceResolver.resolve(command.getAudience());
        Set<String> admins = filterSettings.apply(audience.getUsers(), command);
        Set<String> machines = audience.getMachines();
        if (admins.isEmpty() && machines.isEmpty()) {
            log.info("No recipients left after settings filtering — nothing persisted for '{}'", command.getTitle());
            return Optional.empty();
        }
        return Optional.of(Recipients.of(admins, machines, audience.getCustomers()));
    }

    private Notification store(NotificationCommand command, Recipients recipients) {
        Notification saved = notificationRepository.save(documentMapper.toDocument(command));
        log.debug("Persisted notification {} (admins={}, machines={})",
                saved.getId(), recipients.getUsers().size(), recipients.getMachines().size());
        return saved;
    }

    private Notification storeAndDispatch(NotificationCommand command, Recipients recipients) {
        Notification saved = store(command, recipients);
        try {
            storeRecipientStates(command.getEntity(), saved, recipients);
        } catch (Exception failure) {
            deleteOrphanNotification(saved.getId(), failure);
            throw failure;
        }
        dispatch(saved, recipients);
        return saved;
    }

    private void deleteOrphanNotification(String notificationId, Exception failure) {
        log.error("Deleting notification {} after its recipient write failed, with reason: {}",
                notificationId, failure.getMessage(), failure);
        try {
            notificationRepository.deleteById(notificationId);
        } catch (Exception cleanupFailure) {
            log.error("Could not delete orphan notification {}, with reason: {}",
                    notificationId, cleanupFailure.getMessage(), cleanupFailure);
        }
    }

    private void storeAndPublish(NotificationCommand command, Recipients recipients) {
        Notification saved = store(command, recipients);
        NotificationEntityRef entity = command.getEntity();
        if (!recipients.getUsers().isEmpty()) {
            readStateService.createForAudienceInTransaction(saved, entity, RecipientType.USER, recipients.getUsers(),
                    recipients.getCustomers());
        }
        if (!recipients.getMachines().isEmpty()) {
            readStateService.createForAudienceInTransaction(saved, entity, RecipientType.MACHINE, recipients.getMachines(),
                    recipients.getCustomers());
        }
        events.publishEvent(new NotificationStored(saved, recipients));
    }

    @TransactionalEventListener(phase = AFTER_COMMIT)
    void dispatchCommitted(NotificationStored event) {
        try {
            dispatch(event.notification(), event.recipients());
        } catch (Exception failure) {
            log.warn("Committed notification {} dispatch failed, with reason: {}",
                    event.notification().getId(), failure.getMessage(), failure);
        }
    }

    private void storeRecipientStates(NotificationEntityRef entity, Notification saved, Recipients recipients) {
        if (!recipients.getUsers().isEmpty()) {
            readStateService.createForAudience(saved, entity, RecipientType.USER, recipients.getUsers(),
                    recipients.getCustomers());
        }
        if (!recipients.getMachines().isEmpty()) {
            readStateService.createForAudience(saved, entity, RecipientType.MACHINE, recipients.getMachines(),
                    recipients.getCustomers());
        }
    }

    private void dispatch(Notification saved, Recipients recipients) {
        NotificationCategory category = saved.getCategory();
        Set<String> admins = recipients.getUsers();
        Set<String> machines = recipients.getMachines();
        natsPublisher.ifPresentOrElse(publisher -> {
            for (String userId : admins) {
                publishSafely(() -> publisher.publishToUser(userId, saved, category), saved.getId(), "user", userId);
            }
            for (String machineId : machines) {
                publishSafely(() -> publisher.publishToMachine(machineId, saved, category), saved.getId(), "machine", machineId);
            }
        }, () -> log.debug("NATS publisher disabled — notification {} persisted only; clients reconcile via GraphQL catch-up", saved.getId()));

        if (!admins.isEmpty()) {
            channelDispatcher.dispatch(admins, saved, category);
        }
    }

    private Set<String> withoutOptedOutSafely(Set<String> admins, NotificationCommand command) {
        try {
            return withoutOptedOut(admins, command);
        } catch (Exception failure) {
            log.error("Settings lookup failed for {} admins, with reason: {}", admins.size(), failure.getMessage(), failure);
            return Set.of();
        }
    }

    private Set<String> withoutOptedOut(Set<String> admins, NotificationCommand command) {
        if (admins.isEmpty()) {
            return admins;
        }
        NotificationSettingGroup group = command.getSettingsGroup();
        List<NotificationSettings> rows = settingsRepository.findByUserIdIn(admins);
        if (rows.isEmpty()) {
            return admins;
        }
        Set<String> optedOut = rows.stream()
                .filter(row -> !isEnabledFor(row, group))
                .map(NotificationSettings::getUserId)
                .collect(toSet());
        return admins.stream().filter(adminId -> !optedOut.contains(adminId)).collect(toSet());
    }

    /**
     * Persists an in-place change to an already-broadcast notification and re-publishes it (UPDATED)
     * to its original recipients so live clients upsert the existing card by id. Read-state rows are
     * left untouched — only the notification content changes.
     */
    public void update(Notification updated) {
        if (!notificationsEnabled) {
            log.debug("Notifications feature disabled — update skipped");
            return;
        }

        Notification saved = notificationRepository.save(updated);
        NotificationCategory category = saved.getCategory();

        natsPublisher.ifPresentOrElse(
                publisher -> republishToRecipients(publisher, saved, category),
                () -> log.debug("NATS publisher disabled — notification {} updated in DB only", saved.getId()));
    }

    private void republishToRecipients(NotificationNatsPublisher publisher, Notification saved, NotificationCategory category) {
        List<NotificationReadState> recipients = readStateService.findRecipients(saved.getId());
        for (NotificationReadState recipient : recipients) {
            if (recipient.getStatus() == ReadStatus.DELETED) {
                // The recipient removed this card; re-publishing UPDATED would resurrect it on their client.
                continue;
            }
            publishUpdateSafely(publisher, saved, category, recipient);
        }
    }

    private void publishUpdateSafely(NotificationNatsPublisher publisher, Notification saved,
                                     NotificationCategory category, NotificationReadState recipient) {
        String recipientId = recipient.getRecipientId();
        if (recipient.getRecipientType() == RecipientType.MACHINE) {
            publishSafely(() -> publisher.publishUpdateToMachine(recipientId, saved, category),
                    saved.getId(), "machine", recipientId);
        } else {
            publishSafely(() -> publisher.publishUpdateToUser(recipientId, saved, category),
                    saved.getId(), "user", recipientId);
        }
    }

    private void publishSafely(Runnable publish, String notificationId, String recipientKind, String recipientId) {
        try {
            publish.run();
        } catch (RuntimeException ex) {
            log.warn("NATS publish to {}={} for notification {} failed; recipient will catch up via GraphQL: {}",
                    recipientKind, recipientId, notificationId, ex.getMessage());
        }
    }

    /** Carries the stored notification and its resolved recipients to the commit listener. */
    private record NotificationStored(Notification notification, Recipients recipients) {
    }
}
