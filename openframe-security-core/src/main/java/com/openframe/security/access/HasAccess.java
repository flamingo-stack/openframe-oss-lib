package com.openframe.security.access;

/** An authentication that carries the request's resolved {@link Access}. */
public interface HasAccess {

    /** What the request may do and where. */
    Access getAccess();
}
