package com.openframe.security.oauth.controller.person;

import com.openframe.security.oauth.config.ConditionalOnPersonAuth;
import com.openframe.security.oauth.dto.person.PersonAuthRefusalView;
import com.openframe.security.oauth.exception.person.PersonAuthRefusal;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebInputException;

import static com.openframe.security.oauth.exception.person.PersonAuthRefusal.INVALID_REQUEST;
import static com.openframe.security.oauth.exception.person.PersonAuthRefusal.UPSTREAM_FAILED;

@Slf4j
@RestControllerAdvice(assignableTypes = PersonAuthController.class)
@ConditionalOnPersonAuth
public class PersonAuthExceptionHandler {

    @ExceptionHandler(PersonAuthRefusedException.class)
    public ResponseEntity<PersonAuthRefusalView> handleRefusal(PersonAuthRefusedException refusal) {
        HttpStatus status = refusal.getStatus();
        String code = refusal.getCode();
        String until = refusal.getUntil();
        String attemptId = refusal.getAttemptId();
        PersonAuthRefusalView view = new PersonAuthRefusalView(code, until, attemptId);
        return answer(status, view);
    }

    @ExceptionHandler(ServerWebInputException.class)
    public ResponseEntity<PersonAuthRefusalView> handleInvalidRequest(ServerWebInputException invalid) {
        return answer(INVALID_REQUEST);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<PersonAuthRefusalView> handleWebError(ResponseStatusException webError) {
        HttpStatusCode status = webError.getStatusCode();
        int statusValue = status.value();
        HttpStatus knownStatus = HttpStatus.resolve(statusValue);
        String code = knownStatus == null ? String.valueOf(statusValue) : knownStatus.name();
        PersonAuthRefusalView view = PersonAuthRefusalView.of(code);
        return answer(status, view);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<PersonAuthRefusalView> handleUnexpected(Exception unexpected) {
        log.error("Person auth call failed unexpectedly", unexpected);
        return answer(UPSTREAM_FAILED);
    }

    private static ResponseEntity<PersonAuthRefusalView> answer(PersonAuthRefusal refusal) {
        HttpStatus status = refusal.getStatus();
        String code = refusal.name();
        PersonAuthRefusalView view = PersonAuthRefusalView.of(code);
        return answer(status, view);
    }

    private static ResponseEntity<PersonAuthRefusalView> answer(HttpStatusCode status, PersonAuthRefusalView view) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(view);
    }
}
