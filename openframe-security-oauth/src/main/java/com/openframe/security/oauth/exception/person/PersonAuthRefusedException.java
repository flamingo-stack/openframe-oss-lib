package com.openframe.security.oauth.exception.person;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class PersonAuthRefusedException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final String until;
    private final String attemptId;

    public PersonAuthRefusedException(HttpStatus status, String code) {
        super(code);
        this.status = status;
        this.code = code;
        this.until = null;
        this.attemptId = null;
    }

    public PersonAuthRefusedException(HttpStatus status, String code, String until) {
        super(code);
        this.status = status;
        this.code = code;
        this.until = until;
        this.attemptId = null;
    }

    public PersonAuthRefusedException(HttpStatus status, String code, Throwable cause) {
        super(code, cause);
        this.status = status;
        this.code = code;
        this.until = null;
        this.attemptId = null;
    }

    private PersonAuthRefusedException(String attemptId, HttpStatus status, String code) {
        super(code);
        this.status = status;
        this.code = code;
        this.until = null;
        this.attemptId = attemptId;
    }

    public static PersonAuthRefusedException atSecondStep(String code, String attemptId) {
        return new PersonAuthRefusedException(attemptId, HttpStatus.UNAUTHORIZED, code);
    }

    public static PersonAuthRefusedException of(PersonAuthRefusal refusal) {
        HttpStatus status = refusal.getStatus();
        String code = refusal.name();
        return new PersonAuthRefusedException(status, code);
    }

    public static PersonAuthRefusedException of(PersonAuthRefusal refusal, Throwable cause) {
        HttpStatus status = refusal.getStatus();
        String code = refusal.name();
        return new PersonAuthRefusedException(status, code, cause);
    }

    public boolean hasUntil() {
        return until != null;
    }
}
