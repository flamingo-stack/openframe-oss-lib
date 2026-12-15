package com.openframe.data.document.ticket;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.FieldNameConstants;

import java.util.Locale;

/** The ticket's counterpart in an outside system (a PSA), set through the External API. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@FieldNameConstants
public class TicketExternalRef {
    @NotBlank
    @Size(max = 50)
    private String system;
    // Not named "id": Spring Data would store it as _id.
    @NotBlank
    @Size(max = 100)
    private String externalId;
    @Size(max = 2048)
    private String url;

    /** The stored form: no surrounding spaces, the system in lower case, so "Halo"/" 48213" match "halo"/"48213". */
    public TicketExternalRef normalized() {
        return new TicketExternalRef(normalizeSystem(system), normalizeId(externalId), url == null ? null : url.trim());
    }

    public static String normalizeSystem(String system) {
        return system == null ? null : system.trim().toLowerCase(Locale.ROOT);
    }

    public static String normalizeId(String externalId) {
        return externalId == null ? null : externalId.trim();
    }

}
