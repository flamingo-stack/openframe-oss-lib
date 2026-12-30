package com.openframe.core.installer;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.ToString;

@Getter
@ToString
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class InstallerNameVerdict {

    private static final InstallerNameVerdict ALLOWED = new InstallerNameVerdict(null, null);

    private final InstallerNameRule rule;
    private final String brand;

    public static InstallerNameVerdict allowed() {
        return ALLOWED;
    }

    public static InstallerNameVerdict refused(InstallerNameRule rule, String brand) {
        return new InstallerNameVerdict(rule, brand);
    }

    public boolean isAllowed() {
        return rule == null;
    }
}
