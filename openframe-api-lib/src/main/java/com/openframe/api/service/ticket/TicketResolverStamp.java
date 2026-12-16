package com.openframe.api.service.ticket;

import com.openframe.data.document.ticket.Ticket;
import com.openframe.data.document.ticket.TicketResolver;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;

import static org.springframework.util.StringUtils.hasText;

/**
 * Records who resolved a ticket. The AI assistant acts with the synthetic {@link #AI_AGENT_ID}
 * principal and resolves on the end user's behalf; a closure made by the system itself
 * ({@link #SYSTEM_ID}) is recorded as {@link TicketResolver#AI_AGENT}; anyone else is a technician.
 */
@Component
@RequiredArgsConstructor
public class TicketResolverStamp {

    public static final String AI_AGENT_ID = "AI_AGENT";
    public static final String SYSTEM_ID = "SYSTEM";

    private static final Map<String, TicketResolver> SYNTHETIC_RESOLVERS =
            Map.of(AI_AGENT_ID, TicketResolver.END_USER, SYSTEM_ID, TicketResolver.AI_AGENT);

    private final UserRepository userRepository;

    public void stamp(Ticket ticket, AuthPrincipal principal) {
        TicketResolver syntheticResolver = SYNTHETIC_RESOLVERS.get(principal.getId());
        if (syntheticResolver != null) {
            ticket.setResolvedBy(syntheticResolver);
            ticket.setResolvedById(null);
            ticket.setResolvedByName(null);
            return;
        }
        ticket.setResolvedBy(TicketResolver.TECHNICIAN);
        ticket.setResolvedById(principal.getId());
        String resolverName = resolveName(principal);
        ticket.setResolvedByName(hasText(resolverName) ? resolverName : principal.getId());
    }

    /** Profile name for admins (falls back to the token's display name), token display name otherwise. */
    public String resolveName(AuthPrincipal principal) {
        if (principal == null) {
            return null;
        }
        if (principal.getActorType() != ActorType.ADMIN) {
            return principal.getDisplayName();
        }
        return userRepository.findById(principal.getId())
                .map(TicketUserNames::profileName)
                .filter(name -> hasText(name))
                .orElseGet(principal::getDisplayName);
    }
}
