package com.openframe.api.service.installer;

import com.openframe.data.document.installer.InstallCode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IssuedInstallCode {

    @ToString.Exclude
    private String code;
    private InstallCode installCode;
}
