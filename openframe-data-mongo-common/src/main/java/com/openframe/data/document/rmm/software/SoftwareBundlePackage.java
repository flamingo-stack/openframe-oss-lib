package com.openframe.data.document.rmm.software;

import com.openframe.data.document.packagesearch.BrewPackageType;
import com.openframe.data.document.packagesearch.PackageManagerType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SoftwareBundlePackage {

    private PackageManagerType packageManager;
    private String packageName;
    private BrewPackageType brewPackageType;
    private String version;
    private String softwareId;

    public static List<String> namesOf(List<SoftwareBundlePackage> packages) {
        return packages.stream()
                .map(SoftwareBundlePackage::getPackageName)
                .toList();
    }
}
