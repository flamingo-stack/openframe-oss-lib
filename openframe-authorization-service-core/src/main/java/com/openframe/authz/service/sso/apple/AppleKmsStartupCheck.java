package com.openframe.authz.service.sso.apple;

import com.openframe.authz.keys.signing.KmsEs256Signer;

public class AppleKmsStartupCheck {

    private final KmsEs256Signer signer;

    public AppleKmsStartupCheck(KmsEs256Signer signer) {
        this.signer = signer;
    }

    public void run() {
        throw new UnsupportedOperationException("not implemented");
    }
}
