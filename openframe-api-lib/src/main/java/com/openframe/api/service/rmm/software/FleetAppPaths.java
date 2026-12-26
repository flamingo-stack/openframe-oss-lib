package com.openframe.api.service.rmm.software;

import java.util.List;
import java.util.regex.Pattern;

final class FleetAppPaths {

    private static final Pattern TOP_LEVEL_APP_PATH = Pattern.compile(
            "(/Users/[^/]+)?/Applications/[^/]+\\.app", Pattern.CASE_INSENSITIVE);
    private static final Pattern USER_APPLICATIONS_APP_PATH = Pattern.compile(
            "/Users/[^/]+/Applications/[^/]+\\.app", Pattern.CASE_INSENSITIVE);

    private FleetAppPaths() {
    }

    // true when every top-level copy of the app sits in a user's Applications folder: brew installs a cask into
    // /Applications, so adopting such a copy leaves two
    static boolean userApplicationsOnly(List<String> installedPaths) {
        List<String> topLevelPaths = installedPaths.stream()
                .filter(path -> path != null && TOP_LEVEL_APP_PATH.matcher(path).matches())
                .toList();
        return !topLevelPaths.isEmpty()
                && topLevelPaths.stream().allMatch(path -> USER_APPLICATIONS_APP_PATH.matcher(path).matches());
    }
}
