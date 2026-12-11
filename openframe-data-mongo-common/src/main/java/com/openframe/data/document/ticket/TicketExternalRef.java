package com.openframe.data.document.ticket;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.FieldNameConstants;

/** The ticket's counterpart in an outside system (a PSA), set through the External API. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldNameConstants
public class TicketExternalRef {
    private String system;
    // Not named "id": Spring Data would store it as _id.
    private String externalId;
    private String url;

}
