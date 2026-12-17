package com.openframe.authz.service.sso.apple;

import com.openframe.authz.keys.signing.KmsEs256Signer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Tries the Apple KMS key once after startup, so a broken key shows in the logs before the first Apple login. */
@Slf4j
@RequiredArgsConstructor
public class AppleKmsStartupCheck {

    private final KmsEs256Signer signer;

    public void run() {
        try {
            signer.check();
            log.info("Apple client secret signing in Cloud KMS is ready: {}", signer.versionName());
        } catch (RuntimeException e) {
            log.error("Apple client secret signing in Cloud KMS is not usable, Sign in with Apple will fail: version={} cause={}",
                    signer.versionName(), e.getMessage(), e);
        }
    }
}
