package com.openframe.test.api;

import com.openframe.test.data.dto.apikey.ApiKeyResponse;
import com.openframe.test.data.dto.apikey.CreateApiKeyRequest;
import com.openframe.test.data.dto.apikey.CreateApiKeyResponse;
import com.openframe.test.data.dto.apikey.UpdateApiKeyRequest;
import io.restassured.response.Response;

import java.util.List;

import static com.openframe.test.helpers.RequestSpecHelper.getAuthorizedSpec;
import static io.restassured.RestAssured.given;

/**
 * Client for {@code /api/api-keys} — the internal API-service surface that mints the {@code X-API-Key}
 * credentials the External API authenticates with.
 *
 * <p>Authenticated as the ADMIN session like every other {@code api/*} facade, <em>not</em> with an API
 * key: this is the endpoint you call when you do not have one yet. Keys are scoped to the calling user,
 * so a key can only be read or deleted by the session that created it.
 */
public class ApiKeyApi {

    private static final String API_KEYS = "api/api-keys";
    private static final String BY_ID = API_KEYS + "/{keyId}";
    private static final String REGENERATE = BY_ID + "/regenerate";

    /**
     * Mints a key. The returned {@link CreateApiKeyResponse#getFullKey()} is the only time the secret is
     * ever disclosed — the service stores it hashed — so a caller that means to use the key must keep it.
     */
    public static CreateApiKeyResponse createApiKey(CreateApiKeyRequest request) {
        return given(getAuthorizedSpec())
                .body(request)
                .post(API_KEYS)
                .then().statusCode(201)
                .extract().as(CreateApiKeyResponse.class);
    }

    public static List<ApiKeyResponse> getApiKeys() {
        return given(getAuthorizedSpec())
                .get(API_KEYS)
                .then().statusCode(200)
                .extract().jsonPath().getList(".", ApiKeyResponse.class);
    }

    public static ApiKeyResponse getApiKey(String keyId) {
        return getApiKeyRaw(keyId)
                .then().statusCode(200)
                .extract().as(ApiKeyResponse.class);
    }

    /** Raw form, for asserting that a deleted or replaced key is gone (404). */
    public static Response getApiKeyRaw(String keyId) {
        return given(getAuthorizedSpec())
                .pathParam("keyId", keyId)
                .get(BY_ID);
    }

    /** Partial update: only the non-null fields of {@code request} are applied. */
    public static ApiKeyResponse updateApiKey(String keyId, UpdateApiKeyRequest request) {
        return given(getAuthorizedSpec())
                .pathParam("keyId", keyId)
                .body(request)
                .put(BY_ID)
                .then().statusCode(200)
                .extract().as(ApiKeyResponse.class);
    }

    /**
     * Issues a new secret. The service deletes the key and saves a new one with the same name, description
     * and expiry, so the returned key has a <em>new</em> {@code ak_*} id — the old id stops resolving.
     */
    public static CreateApiKeyResponse regenerateApiKey(String keyId) {
        return regenerateApiKeyRaw(keyId)
                .then().statusCode(200)
                .extract().as(CreateApiKeyResponse.class);
    }

    public static Response regenerateApiKeyRaw(String keyId) {
        return given(getAuthorizedSpec())
                .pathParam("keyId", keyId)
                .post(REGENERATE);
    }

    /** Deletes the key and its statistics document. Only a disabled or expired key can be deleted. */
    public static void deleteApiKey(String keyId) {
        deleteApiKeyRaw(keyId).then().statusCode(204);
    }

    /** Raw form, for teardown paths that want to report a failure rather than throw on one. */
    public static Response deleteApiKeyRaw(String keyId) {
        return given(getAuthorizedSpec())
                .pathParam("keyId", keyId)
                .delete(BY_ID);
    }

    /**
     * Disables the key, then deletes it: an active key cannot be deleted (409 {@code API_KEY_ACTIVE}). Raw, for
     * teardown paths; a failed disable still tries the delete, and the delete's response is returned.
     */
    public static Response disableAndDeleteApiKeyRaw(String keyId) {
        given(getAuthorizedSpec())
                .pathParam("keyId", keyId)
                .body(UpdateApiKeyRequest.builder().enabled(false).build())
                .put(BY_ID);
        return deleteApiKeyRaw(keyId);
    }
}
