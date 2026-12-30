package com.openframe.featureflags;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.security.access.PublicOperation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Collection;
import java.util.List;
import java.util.Map;

@PublicOperation(reason = "UI feature flags, no tenant data")
@Slf4j
@DgsComponent
@RequiredArgsConstructor
public class FeFeatureFlagDataFetcher {

    private final FeFeatureFlagService featureFlagService;

    @DgsQuery
    public List<FeFeatureFlag> feFeatureFlags(@InputArgument List<String> names) {
        Map<String, Boolean> flags = featureFlagService.getEffectiveFlags();

        Collection<String> keys = (names == null || names.isEmpty())
                ? flags.keySet()
                : names;

        return keys.stream()
                .map(name -> FeFeatureFlag.builder()
                        .name(name)
                        .enabled(flags.getOrDefault(name, false))
                        .build())
                .toList();
    }
}
