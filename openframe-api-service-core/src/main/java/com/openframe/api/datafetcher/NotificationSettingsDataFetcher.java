package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.NotificationSettingsView;
import com.openframe.api.dto.NotificationTypeSettingInput;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.NotificationSettingsService;
import com.openframe.api.support.CurrentPrincipalSupport;
import com.openframe.security.access.StaffOnly;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

import java.util.List;

@StaffOnly
@DgsComponent
@RequiredArgsConstructor
public class NotificationSettingsDataFetcher {

    private final NotificationSettingsService notificationSettingsService;
    private final ApiServiceAudit apiServiceAudit;

    @DgsQuery
    public NotificationSettingsView notificationSettings(@AuthenticationPrincipal AuthPrincipal principal) {
        String userId = CurrentPrincipalSupport.requireHumanUserId(principal);
        return notificationSettingsService.get(userId);
    }

    @DgsMutation
    public NotificationSettingsView updateNotificationSettings(
            @InputArgument Boolean enabled,
            @InputArgument(collectionType = NotificationTypeSettingInput.class)
            List<NotificationTypeSettingInput> typeSettings,
            @AuthenticationPrincipal AuthPrincipal principal) {
        return apiServiceAudit.updateNotificationSettings(principal.getId(), enabled, typeSettings,
                () -> notificationSettingsService.get(CurrentPrincipalSupport.requireHumanUserId(principal)),
                () -> notificationSettingsService.update(CurrentPrincipalSupport.requireHumanUserId(principal),
                        enabled, typeSettings));
    }
}
