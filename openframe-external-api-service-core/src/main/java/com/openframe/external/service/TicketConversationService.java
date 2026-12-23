package com.openframe.external.service;

import com.openframe.api.dto.shared.PageInfo;
import com.openframe.api.dto.ticket.conversation.ConversationAuthor;
import com.openframe.api.dto.ticket.conversation.ConversationAuthorRole;
import com.openframe.api.dto.ticket.conversation.ConversationEntry;
import com.openframe.api.dto.ticket.conversation.ConversationEntryType;
import com.openframe.api.dto.ticket.conversation.ConversationPosition;
import com.openframe.api.dto.ticket.conversation.ConversationSlice;
import com.openframe.api.service.ticket.spi.TicketConversationSource;
import com.openframe.data.document.ticket.TicketNote;
import com.openframe.data.document.user.User;
import com.openframe.data.repository.ticket.TicketNoteRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.external.dto.ticket.TicketConversationResponse;
import com.openframe.external.util.ExternalCursors;
import com.openframe.security.authentication.AuthPrincipal;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.springframework.util.StringUtils.hasText;

/** A ticket's conversation for the external API: client-visible messages merged with internal notes, oldest first. */
@Service
public class TicketConversationService {

    public static final int DEFAULT_LIMIT = 50;
    private static final Sort OLDEST_FIRST = Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id"));

    private final TicketReadService ticketReadService;
    private final TicketNoteRepository ticketNoteRepository;
    private final UserRepository userRepository;
    private final Optional<TicketConversationSource> conversationSource;

    public TicketConversationService(TicketReadService ticketReadService, TicketNoteRepository ticketNoteRepository,
                                     UserRepository userRepository, Optional<TicketConversationSource> conversationSource) {
        this.ticketReadService = ticketReadService;
        this.ticketNoteRepository = ticketNoteRepository;
        this.userRepository = userRepository;
        this.conversationSource = conversationSource;
    }

    public TicketConversationResponse getConversation(AuthPrincipal principal, String ticketId, String cursor, int limit) {
        ConversationPosition after = ExternalCursors.decodeConversation(cursor);
        ticketReadService.requireTicket(principal, ticketId);

        // One extra entry tells whether another page follows.
        ConversationSlice messages = messagesAfter(ticketId, after, limit + 1);
        ConversationPosition readTo = messages.readTo();
        List<ConversationEntry> window = Stream.concat(notesAfter(ticketId, after, limit + 1), messages.entries().stream())
                .filter(entry -> readTo == null || entry.position().compareTo(readTo) <= 0)
                .sorted(Comparator.comparing(ConversationEntry::position))
                .limit(limit + 1L)
                .toList();
        List<ConversationEntry> page = withTechnicianNames(window.subList(0, Math.min(limit, window.size())));
        // The source stopped short: the page ends where it stopped, and the next one reads on from there.
        boolean stoppedShort = readTo != null && window.size() <= limit;

        PageInfo pageInfo = PageInfo.builder()
                .hasNextPage(window.size() > limit || stoppedShort)
                .hasPreviousPage(after != null)
                .startCursor(page.isEmpty() ? null : ExternalCursors.encodeConversation(page.getFirst().position()))
                .endCursor(endCursor(page, stoppedShort ? readTo : null))
                .build();
        return new TicketConversationResponse(page, pageInfo);
    }

    private static String endCursor(List<ConversationEntry> page, ConversationPosition readTo) {
        if (readTo != null) {
            return ExternalCursors.encodeConversation(readTo);
        }
        return page.isEmpty() ? null : ExternalCursors.encodeConversation(page.getLast().position());
    }

    private Stream<ConversationEntry> notesAfter(String ticketId, ConversationPosition after, int limit) {
        List<TicketNote> notes = after == null
                ? ticketNoteRepository.findByTicketId(ticketId, OLDEST_FIRST, Limit.of(limit))
                : ticketNoteRepository.findByTicketIdAfter(ticketId, after.createdAt(), after.id(), OLDEST_FIRST, Limit.of(limit));
        return notes.stream().map(TicketConversationService::toEntry);
    }

    private ConversationSlice messagesAfter(String ticketId, ConversationPosition after, int limit) {
        return conversationSource.map(source -> source.messagesAfter(ticketId, after, limit))
                .orElseGet(() -> ConversationSlice.complete(List.of()));
    }

    private static ConversationEntry toEntry(TicketNote note) {
        return new ConversationEntry(note.getId(), ConversationEntryType.NOTE, null,
                new ConversationAuthor(ConversationAuthorRole.TECHNICIAN, note.getAuthorId(), null),
                note.getContent(), note.getCreatedAt(), note.getUpdatedAt(), null, List.of());
    }

    private List<ConversationEntry> withTechnicianNames(List<ConversationEntry> entries) {
        Set<String> technicianIds = entries.stream()
                .map(ConversationEntry::author)
                .filter(TicketConversationService::isUnnamedTechnician)
                .map(ConversationAuthor::id)
                .collect(Collectors.toSet());
        if (technicianIds.isEmpty()) {
            return entries;
        }
        Map<String, String> names = userRepository.findAllById(technicianIds).stream()
                .filter(user -> !fullName(user).isEmpty())
                .collect(Collectors.toMap(User::getId, TicketConversationService::fullName, (a, b) -> a));
        return entries.stream()
                .map(entry -> isUnnamedTechnician(entry.author()) && names.containsKey(entry.author().id())
                        ? entry.withAuthor(entry.author().withName(names.get(entry.author().id())))
                        : entry)
                .toList();
    }

    private static boolean isUnnamedTechnician(ConversationAuthor author) {
        return author != null && author.role() == ConversationAuthorRole.TECHNICIAN && hasText(author.id()) && author.name() == null;
    }

    private static String fullName(User user) {
        return Stream.of(user.getFirstName(), user.getLastName())
                .filter(part -> hasText(part))
                .map(String::trim)
                .collect(Collectors.joining(" "));
    }
}
