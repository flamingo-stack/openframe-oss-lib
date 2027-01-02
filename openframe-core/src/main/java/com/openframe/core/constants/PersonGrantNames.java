package com.openframe.core.constants;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PersonGrantNames {

    public static final String CLIENT_ACCOUNT_GRANT = "urn:openframe:params:oauth:grant-type:client-account";
    public static final String CLIENT_ACCOUNT_REFRESH_GRANT =
            "urn:openframe:params:oauth:grant-type:client-account-refresh";

    public static final String ADDRESS = "address";
    public static final String PASSWORD = "password";
    public static final String MACHINE_ID = "machine_id";
}
