package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsProductType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdatePolicyFilterInput {

    // Null or empty = every product type.
    private List<OsProductType> osProductTypes;

    // true: the policies with no product type, together with those of osProductTypes when given.
    private Boolean withoutOsProductType;

    // Null or empty = every organization.
    private List<String> organizationIds;
}
