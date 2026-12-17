package com.openframe.client.exception;

public class MalformedOsUpdateInstallResultException extends RuntimeException {

    public MalformedOsUpdateInstallResultException(String message) {
        super(message);
    }

    public MalformedOsUpdateInstallResultException(String message, Throwable cause) {
        super(message, cause);
    }
}
