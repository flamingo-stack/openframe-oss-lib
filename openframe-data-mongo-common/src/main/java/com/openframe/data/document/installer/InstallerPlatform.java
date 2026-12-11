package com.openframe.data.document.installer;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.Arrays;
import java.util.Optional;

@Getter
@Accessors(fluent = true)
@AllArgsConstructor
public enum InstallerPlatform {

    WINDOWS("windows", ".exe"),
    MACOS("macos", ".pkg");

    private final String value;
    private final String fileExtension;

    public static Optional<InstallerPlatform> parse(String value) {
        return Arrays.stream(values())
                .filter(platform -> platform.value.equals(value))
                .findFirst();
    }
}
