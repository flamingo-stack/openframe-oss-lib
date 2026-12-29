package com.openframe.api.service.mdm;

import com.openframe.core.exception.BadRequestException;
import com.openframe.data.document.access.UserType;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.document.ticket.TicketStatusKind;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.ticket.TicketStatusDefinitionRepository;
import com.openframe.data.repository.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Checks that a profile can use the ticket status and technician chosen in its workspace. Any active staff member of
 * the workspace may be the technician, whatever their role, as when a ticket is assigned by hand (design doc #55):
 * a Technician or a custom role keeps no legacy role in {@code roles}.
 */
@Component
@RequiredArgsConstructor
public class WindowsProfileTicketRuleValidator {

    private static final Set<TicketStatusKind> ALLOWED_STATUSES = Set.of(TicketStatusKind.TECH_REQUIRED, TicketStatusKind.CUSTOM);
    private final TicketStatusDefinitionRepository ticketStatuses;
    private final UserRepository users;

    public void validate(String tenant, MdmProfileIncidentRule rule) {
        validate(tenant, rule.ticketStatusId(), rule.ticketAssigneeId());
    }

    public void validate(String tenant, String statusId, String assigneeId) {
        if (statusId != null && ticketStatuses.findById(statusId)
                .filter(status -> tenant.equals(status.getTenantId()) && ALLOWED_STATUSES.contains(status.getKind()))
                .isEmpty()) {
            throw new BadRequestException("Choose an open ticket status from this workspace");
        }
        if (assigneeId != null && users.findById(assigneeId)
                .filter(user -> tenant.equals(user.getTenantId()) && user.getStatus() == UserStatus.ACTIVE)
                .filter(WindowsProfileTicketRuleValidator::isStaff)
                .isEmpty()) {
            throw new BadRequestException("Choose an active technician from this workspace");
        }
    }

    /** Whether {@code user} is staff: a person without a stored role is, as before roles. */
    private static boolean isStaff(User user) {
        return user.getAccess() == null || user.getAccess().getUserType() != UserType.CLIENT;
    }
}
