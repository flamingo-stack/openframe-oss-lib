package com.openframe.authz.keys.signing;

/** The state and algorithm Cloud KMS reports for a key version. */
public record KmsKeyVersion(String state, String algorithm) {
}
