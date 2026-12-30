package com.openframe.sdk.fleetmdm;

import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import com.openframe.sdk.fleetmdm.exception.FleetMdmArgumentException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmException;
import com.openframe.sdk.fleetmdm.exception.FleetMdmNotFoundException;
import com.openframe.sdk.fleetmdm.model.AddQueryHostsResult;
import com.openframe.sdk.fleetmdm.model.AffectedSoftware;
import com.openframe.sdk.fleetmdm.model.FleetSoftware;
import com.openframe.sdk.fleetmdm.model.Host;
import com.openframe.sdk.fleetmdm.model.HostEncryptionKey;
import com.openframe.sdk.fleetmdm.model.HostSearchRequest;
import com.openframe.sdk.fleetmdm.model.HostSearchResponse;
import com.openframe.sdk.fleetmdm.model.HostSoftwareResponse;
import com.openframe.sdk.fleetmdm.model.HostUnlockPin;
import com.openframe.sdk.fleetmdm.model.HostVulnerabilityInventory;
import com.openframe.sdk.fleetmdm.model.QueryResult;
import com.openframe.sdk.fleetmdm.model.LiveQueryCampaign;
import com.openframe.sdk.fleetmdm.model.OsquerySchemaSearchRequest;
import com.openframe.sdk.fleetmdm.model.OsquerySchemaSearchResponse;
import com.openframe.sdk.fleetmdm.model.RunLiveQueryRequest;
import com.openframe.sdk.fleetmdm.model.Policy;
import com.openframe.sdk.fleetmdm.model.ScheduledQueriesResponse;
import com.openframe.sdk.fleetmdm.model.Query;
import com.openframe.sdk.fleetmdm.model.CreatePolicyRequest;
import com.openframe.sdk.fleetmdm.model.UpdatePolicyRequest;
import com.openframe.sdk.fleetmdm.model.CreateScheduledQueryRequest;
import com.openframe.sdk.fleetmdm.model.UpdateScheduledQueryRequest;
import com.openframe.sdk.fleetmdm.model.SoftwareTitle;
import com.openframe.sdk.fleetmdm.model.SoftwareTitleRequest;
import com.openframe.sdk.fleetmdm.model.SoftwareTitlesResponse;
import com.openframe.sdk.fleetmdm.model.VulnerabilitiesResponse;
import com.openframe.sdk.fleetmdm.model.Vulnerability;
import com.openframe.sdk.fleetmdm.model.VulnerabilityRequest;
import com.openframe.sdk.fleetmdm.model.WindowsWipeType;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

/**
 * Main client for working with Fleet MDM REST API
 */
public class FleetMdmClient {

    private static final String HTTP_GET = "GET";
    private static final String EMPTY_REQUEST_BODY = "";
    private static final String HTTP_POST = "POST";
    private static final String HTTP_PUT = "PUT";
    private static final String HTTP_PATCH = "PATCH";
    private static final String HTTP_DELETE = "DELETE";
    private static final HostAssignmentAction ASSIGN_HOSTS = new HostAssignmentAction("assign", "assign hosts to ");
    private static final HostAssignmentAction REMOVE_HOSTS = new HostAssignmentAction("remove", "remove hosts from ");

    private static final String HOSTS_URL = "/api/v1/fleet/hosts";
    private static final String HOSTS_COUNT_URL = "/api/v1/fleet/hosts/count";
    private static final String HOST_BY_IDENTIFIER_URL = "/api/v1/fleet/hosts/identifier/";
    private static final String QUERIES_URL = "/api/v1/fleet/queries";
    private static final String POLICIES_URL = "/api/v1/fleet/global/policies";
    private static final String GET_ENROLL_SECRET_URL = "/api/latest/fleet/spec/enroll_secret";
    private static final String LIVE_QUERY_RUN_URL = "/api/v1/fleet/queries/run";
    private static final String OSQUERY_SCHEMA_SEARCH_URL = "/api/v1/fleet/osquery/schema/search";
    private static final String POLICIES_DELETE_URL = "/api/latest/fleet/policies/delete";
    private static final String VULNERABILITIES_URL = "/api/latest/fleet/vulnerabilities";
    private static final String SOFTWARE_TITLES_URL = "/api/latest/fleet/software/titles";
    private static final String SOFTWARE_VERSIONS_URL = "/api/latest/fleet/software/versions/";
    private static final String VULNERABILITY_DETAIL_URL = "/api/latest/fleet/vulnerabilities/";
    private static final String INCLUDE_MANAGED_QUERY = "?include_openframe_managed=1";
    private static final String CONFIG_URL = "/api/latest/fleet/config";
    private static final String LOCK_MESSAGE_FIELD = "message";
    private static final String UNLOCK_PIN_FIELD = "unlock_pin";
    private static final String ENCRYPTION_KEY_FIELD = "encryption_key";
    private static final String KEY_FIELD = "key";
    private static final String KEY_UPDATED_AT_FIELD = "updated_at";
    private static final String KEY_PROTECTOR_ID_FIELD = "key_protector_id";
    private static final String MDM_FIELD = "mdm";
    private static final String WINDOWS_MDM_ENABLED_FIELD = "windows_enabled_and_configured";
    private static final String DISK_ENCRYPTION_HOSTS_URL = "/api/v1/fleet/disk_encryption/hosts";
    private static final String APPLIED_HOSTS_FIELD = "hosts";
    private static final String ADDED_HOSTS_FIELD = "added";
    private static final String LIFTED_HOSTS_FIELD = "lifted";
    private static final String GENERATION_FIELD = "generation";
    private static final String MAX_LIFT_FIELD = "max_lift";
    private static final int HTTP_NOT_FOUND = 404;
    private static final int HTTP_SUCCESS_FROM = 200;
    private static final int HTTP_SUCCESS_UNTIL = 300;

    private static final String WINDOWS_PROFILES_URL = "/api/v1/fleet/openframe/windows_profiles";
    private static final String WINDOWS_PROFILE_ENROLLED_HOST_COUNT_URL = WINDOWS_PROFILES_URL + "/enrolled_host_count";
    private static final String WINDOWS_PROFILE_HOSTS_SUFFIX = "/hosts";
    private static final String WINDOWS_PROFILE_STATUS_SUFFIX = "/status";
    private static final String WINDOWS_PROFILE_RESEND_SUFFIX = "/resend";

    private static final String HOST_IDS_FIELD = "host_ids";
    private static final String SKIP_UNKNOWN_FIELD = "skip_unknown";
    private static final String ASSIGNMENT_GENERATION_FIELD = "assignment_generation";
    private static final String PROFILE_UUID_FIELD = "profile_uuid";
    private static final String PROFILE_NAME_FIELD = "name";
    private static final String PROFILE_SYNCML_FIELD = "syncml";
    private static final String PROFILES_FIELD = "profiles";
    private static final String PROFILE_HOSTS_FIELD = "hosts";
    private static final String PROFILE_HOST_ID_FIELD = "host_id";
    private static final String PROFILE_HOST_UUID_FIELD = "host_uuid";
    private static final String PROFILE_STATUS_FIELD = "status";
    private static final String PROFILE_DETAIL_FIELD = "detail";
    private static final String ENROLLED_HOST_COUNT_FIELD = "count";
    private static final String INCLUDE_HOST_IDS_FIELD = "include_host_ids";

    private static final Pattern WINDOWS_PROFILE_ID = Pattern.compile(
            "w[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    static final String TENANT_ID_HEADER = "X-Tenant-Id";

    private final String baseUrl;
    private final String apiToken;
    private final String tenantId;
    private final HttpClient httpClient;

    /**
     * Thread-safe reusable {@link ObjectMapper}. Creating it once is cheaper than instantiating a new one
     * every request.
     */
    // Jackson 2 behaviour (lenient primitives, declaration order), as openframe-core's Jackson2Compatibility;
    // the SDK does not depend on it
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .build();

    /**
     * The single place where a failed Fleet call becomes an unchecked {@link FleetMdmException}.
     *
     * <p>{@link FleetMdmApiException} keeps its own type so callers can still react to an HTTP
     * status. An interrupt re-arms the thread's interrupt flag before wrapping: once the checked
     * {@code InterruptedException} is gone from the signature, that flag is the only thing left
     * telling the caller that its thread is being shut down.
     *
     * @param action what the call was trying to do, phrased to follow "Failed to" /
     *               "Interrupted while trying to" (e.g. {@code "fetch Fleet query 7"})
     */
    private <T> T call(String action, FleetCall<T> body) {
        try {
            return body.execute();
        } catch (FleetMdmApiException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FleetMdmException("Interrupted while trying to " + action, e);
        } catch (FleetMdmException e) {
            throw e;
        } catch (Exception e) {
            throw new FleetMdmException("Failed to " + action, e);
        }
    }

    /**
     * Constructor intended for unit-tests – allows passing a pre-configured or mocked {@link HttpClient}.
     */
    FleetMdmClient(String baseUrl, String apiToken, HttpClient httpClient) {
        this(baseUrl, apiToken, null, httpClient);
    }

    FleetMdmClient(String baseUrl, String apiToken, String tenantId, HttpClient httpClient) {
        this.baseUrl  = baseUrl;
        this.apiToken = apiToken;
        this.tenantId = tenantId;
        this.httpClient = httpClient;
    }

    /**
     * @param baseUrl  Base URL of Fleet MDM (e.g., https://fleet.example.com)
     * @param apiToken API token for authorization
     */
    public FleetMdmClient(String baseUrl, String apiToken) {
        this(baseUrl, apiToken, (String) null);
    }

    public FleetMdmClient(String baseUrl, String apiToken, String tenantId) {
        this.baseUrl = baseUrl;
        this.apiToken = apiToken;
        this.tenantId = tenantId;
        this.httpClient = HttpClient.newHttpClient();
    }

    /**
     * Get a single host by ID from Fleet MDM
     * @param id Host ID
     * @return Host object or null if not found
     */
    public Host getHostById(long id) {
        String url = baseUrl + HOSTS_URL + "/" + id + "?exclude_software=true";
        String hostLabel = String.valueOf(id);
        return getHost(hostLabel, url, Host.class);
    }

    // Fleet matches hostname, osquery_host_id, node key, uuid or serial and answers the first hit: callers check the field they meant.
    public Host getHostByIdentifier(String identifier) {
        validateIdentifier(identifier);
        String encodedIdentifier = URLEncoder.encode(identifier, StandardCharsets.UTF_8).replace("+", "%20");
        String url = baseUrl + HOST_BY_IDENTIFIER_URL + encodedIdentifier + "?exclude_software=true";
        Host host = getHost(identifier, url, Host.class);
        if (host == null) {
            throw new FleetMdmNotFoundException("Fleet host not found for identifier " + identifier, "");
        }
        return host;
    }

    public HostVulnerabilityInventory getHostVulnerabilityInventoryById(long id) {
        String url = baseUrl + HOSTS_URL + "/" + id;
        String hostLabel = String.valueOf(id);
        return getHost(hostLabel, url, HostVulnerabilityInventory.class);
    }

    public HostSoftwareResponse listHostSoftware(long hostId, int page, int perPage) {
        String action = "list software of Fleet host " + hostId;
        return call(action, () -> {
            String path = HOSTS_URL + "/" + hostId + "/software?page=" + page + "&per_page=" + perPage;
            HttpResponse<String> response = sendRequest(path, HTTP_GET, null);
            if (response.statusCode() == 404) {
                return null;
            }
            checkResponse(response, action);
            return MAPPER.readValue(response.body(), HostSoftwareResponse.class);
        });
    }

    public boolean deleteHost(long hostId) {
        String action = "delete Fleet host " + hostId;
        return call(action, () -> {
            HttpResponse<String> response = sendRequest(HOSTS_URL + "/" + hostId, HTTP_DELETE, null);
            if (response.statusCode() == HTTP_NOT_FOUND) {
                return false;
            }
            checkResponse(response, action);
            return true;
        });
    }

    public void wipeHost(long hostId, WindowsWipeType wipeType) {
        Map<String, Object> payload = Map.of("windows", Map.of("wipe_type", wipeType.getValue()));
        postToHost(hostId, "wipe", payload);
    }

    public void lockHost(long hostId, String message) {
        Map<String, Object> payload = Map.of(LOCK_MESSAGE_FIELD, message);
        postToHost(hostId, "lock", payload);
    }

    private void postToHost(long hostId, String command, Map<String, Object> payload) {
        String action = command + " Fleet host " + hostId;
        call(action, () -> {
            String body = MAPPER.writeValueAsString(payload);
            String path = HOSTS_URL + "/" + hostId + "/" + command;
            HttpResponse<String> response = sendRequest(path, HTTP_POST, body);
            if (response.statusCode() == HTTP_NOT_FOUND) {
                throw new FleetMdmNotFoundException("Fleet host not found: " + hostId, response.body());
            }
            checkResponse(response, action);
            return null;
        });
    }

    public HostEncryptionKey getHostEncryptionKey(long hostId) {
        String action = "read the disk encryption key of Fleet host " + hostId;
        return call(action, () -> {
            HttpResponse<String> response = sendRequest(HOSTS_URL + "/" + hostId + "/encryption_key", HTTP_GET, null);
            checkSecretResponse(response, action, "No disk encryption key for Fleet host " + hostId);
            String body = response.body();
            return parseEncryptionKey(body, hostId);
        });
    }

    public HostUnlockPin getHostUnlockPin(long hostId) {
        String action = "read the unlock PIN of Fleet host " + hostId;
        return call(action, () -> {
            HttpResponse<String> response = sendRequest(HOSTS_URL + "/" + hostId + "/unlock", HTTP_POST, null);
            checkSecretResponse(response, action, "Fleet host not found: " + hostId);
            String body = response.body();
            return parseUnlockPin(body, hostId);
        });
    }

    private static HostUnlockPin parseUnlockPin(String body, long hostId) {
        String pin;
        try {
            pin = MAPPER.readTree(body).path(UNLOCK_PIN_FIELD).asString("");
        } catch (JacksonException unreadable) {
            throw new FleetMdmException("Fleet answered the unlock PIN of host " + hostId + " with unreadable JSON");
        }
        if (pin.isBlank()) {
            throw new FleetMdmException("Fleet answered without the unlock PIN of host " + hostId);
        }
        return new HostUnlockPin(hostId, pin);
    }

    private static void checkSecretResponse(HttpResponse<String> response, String action, String notFound) {
        int status = response.statusCode();
        if (status == HTTP_NOT_FOUND) {
            throw new FleetMdmNotFoundException(notFound, "");
        }
        if (!isSuccessful(response)) {
            String answer = response.body();
            String reason = reasonOf(answer);
            throw new FleetMdmApiException(action + " failed with HTTP " + status, status, "", reason);
        }
    }

    private static HostEncryptionKey parseEncryptionKey(String body, long hostId) {
        JsonNode encryptionKey;
        try {
            JsonNode root = MAPPER.readTree(body);
            encryptionKey = root.path(ENCRYPTION_KEY_FIELD);
        } catch (JacksonException unreadable) {
            throw new FleetMdmException("Fleet answered the disk encryption key of host " + hostId + " with unreadable JSON");
        }
        String key = encryptionKey.path(KEY_FIELD).asString("");
        String updatedAt = encryptionKey.path(KEY_UPDATED_AT_FIELD).asString("");
        if (hasNoReadableKey(key, updatedAt)) {
            throw new FleetMdmException("Fleet answered without the disk encryption key of host " + hostId);
        }
        Instant storedAt;
        try {
            storedAt = Instant.parse(updatedAt);
        } catch (DateTimeParseException unparsable) {
            throw new FleetMdmException("Fleet answered the disk encryption key of host " + hostId + " with an unreadable time");
        }
        String keyProtectorId = encryptionKey.path(KEY_PROTECTOR_ID_FIELD).asString("");
        return new HostEncryptionKey(key, storedAt, keyProtectorId.isBlank() ? null : keyProtectorId);
    }

    private static boolean hasNoReadableKey(String key, String updatedAt) {
        return key.isBlank() || updatedAt.isBlank();
    }

    public DiskEncryptionHosts replaceHostDiskEncryption(List<Long> hostIds, long generation) {
        Map<String, Object> payload = replacement(hostIds, generation);
        return sendReplacement(payload);
    }

    public DiskEncryptionHosts replaceHostDiskEncryption(List<Long> hostIds, long generation, long maxLift) {
        Map<String, Object> payload = replacement(hostIds, generation);
        payload.put(MAX_LIFT_FIELD, maxLift);
        return sendReplacement(payload);
    }

    private static Map<String, Object> replacement(List<Long> hostIds, long generation) {
        if (hostIds == null) {
            throw new FleetMdmArgumentException("hostIds must not be null");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(HOST_IDS_FIELD, hostIds);
        payload.put(GENERATION_FIELD, generation);
        return payload;
    }

    private DiskEncryptionHosts sendReplacement(Map<String, Object> payload) {
        String action = "replace the Fleet hosts required to encrypt";
        String body = MAPPER.writeValueAsString(payload);
        HttpResponse<String> response = call(action, () -> sendRequest(DISK_ENCRYPTION_HOSTS_URL, HTTP_PUT, body));
        checkResponse(response, action);
        return diskEncryptionHosts(response.body());
    }

    private static DiskEncryptionHosts diskEncryptionHosts(String body) {
        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (JacksonException unreadable) {
            throw new FleetMdmException("Fleet answered the disk encryption change with unreadable JSON");
        }
        return new DiskEncryptionHosts(count(root, APPLIED_HOSTS_FIELD), count(root, ADDED_HOSTS_FIELD),
                count(root, LIFTED_HOSTS_FIELD));
    }

    private static long count(JsonNode root, String field) {
        JsonNode value = root.path(field);
        if (!value.canConvertToLong()) {
            throw new FleetMdmException("Fleet answered the disk encryption change without the \"" + field + "\" count");
        }
        return value.asLong();
    }

    public boolean isWindowsMdmEnabled() {
        String action = "read whether Windows MDM is on in Fleet";
        HttpResponse<String> response = call(action, () -> sendRequest(CONFIG_URL, HTTP_GET, null));
        checkResponse(response, action);
        return windowsMdmEnabled(response.body());
    }

    private static boolean windowsMdmEnabled(String body) {
        JsonNode enabled;
        try {
            JsonNode root = MAPPER.readTree(body);
            enabled = root.path(MDM_FIELD).path(WINDOWS_MDM_ENABLED_FIELD);
        } catch (JacksonException unreadable) {
            throw new FleetMdmException("Fleet answered its config with unreadable JSON");
        }
        if (!enabled.isBoolean()) {
            throw new FleetMdmException("Fleet answered its config without \"mdm." + WINDOWS_MDM_ENABLED_FIELD + "\"");
        }
        return enabled.booleanValue();
    }

    public void setWindowsMdmServerUrl(String windowsServerUrl) {
        if (windowsServerUrl == null || windowsServerUrl.isBlank()) {
            throw new FleetMdmArgumentException("Windows MDM server URL cannot be blank");
        }
        String action = "set the Fleet Windows MDM address";
        call(action, () -> {
            String body = MAPPER.writeValueAsString(Map.of("mdm", Map.of("windows_server_url", windowsServerUrl)));
            HttpResponse<String> response = sendRequest(CONFIG_URL, HTTP_PATCH, body);
            checkResponse(response, action);
            return null;
        });
    }

    public WindowsProfile createWindowsProfile(String profileId, String name, String syncml, List<Long> hostIds) {
        requireWindowsProfileTenant();
        windowsProfilePath(profileId);
        String action = "create Windows MDM profile";
        return call(action, () -> {
            String body = MAPPER.writeValueAsString(Map.of(
                    PROFILE_UUID_FIELD, profileId,
                    PROFILE_NAME_FIELD, name,
                    PROFILE_SYNCML_FIELD, syncml,
                    HOST_IDS_FIELD, hostIds));
            HttpResponse<String> response = sendRequest(WINDOWS_PROFILES_URL, HTTP_POST, body);
            checkResponse(response, action);
            return MAPPER.readValue(response.body(), WindowsProfile.class);
        });
    }

    public List<WindowsProfile> listWindowsProfiles() {
        requireWindowsProfileTenant();
        String action = "list Windows MDM profiles";
        return call(action, () -> {
            HttpResponse<String> response = sendRequest(WINDOWS_PROFILES_URL, HTTP_GET, null);
            checkResponse(response, action);
            return MAPPER.convertValue(requireNode(response.body(), PROFILES_FIELD), new TypeReference<>() {});
        });
    }

    public WindowsProfile getWindowsProfile(String profileId) {
        String path = windowsProfilePath(profileId);
        String action = "read Windows MDM profile";
        return call(action, () -> {
            HttpResponse<String> response = sendRequest(path, HTTP_GET, null);
            checkResponse(response, action);
            return MAPPER.readValue(response.body(), WindowsProfile.class);
        });
    }

    public void replaceWindowsProfileHosts(String profileId, List<Long> hostIds, long assignmentGeneration) {
        String path = windowsProfilePath(profileId) + WINDOWS_PROFILE_HOSTS_SUFFIX;
        String action = "replace Windows MDM profile targets";
        call(action, () -> {
            String body = MAPPER.writeValueAsString(Map.of(HOST_IDS_FIELD, hostIds,
                    ASSIGNMENT_GENERATION_FIELD, assignmentGeneration));
            checkResponse(sendRequest(path, HTTP_PUT, body), action);
            return null;
        });
    }

    public void deleteWindowsProfile(String profileId) {
        String path = windowsProfilePath(profileId);
        String action = "delete Windows MDM profile";
        call(action, () -> {
            checkResponse(sendRequest(path, HTTP_DELETE, null), action);
            return null;
        });
    }

    public void retryWindowsProfile(String profileId, long hostId) {
        String path = windowsProfilePath(profileId) + WINDOWS_PROFILE_HOSTS_SUFFIX
                + "/" + hostId + WINDOWS_PROFILE_RESEND_SUFFIX;
        String action = "retry Windows MDM profile";
        call(action, () -> {
            checkResponse(sendRequest(path, HTTP_POST, null), action);
            return null;
        });
    }

    public List<WindowsProfileHostStatus> getWindowsProfileStatuses(String profileId) {
        String path = windowsProfilePath(profileId) + WINDOWS_PROFILE_STATUS_SUFFIX;
        String action = "read Windows MDM profile status";
        return call(action, () -> {
            HttpResponse<String> response = sendRequest(path, HTTP_GET, null);
            checkResponse(response, action);
            return MAPPER.convertValue(requireNode(response.body(), PROFILE_HOSTS_FIELD), new TypeReference<>() {});
        });
    }

    public long countEnrolledWindowsProfileHosts(List<Long> hostIds) {
        requireWindowsProfileTenant();
        String action = "count enrolled Windows profile hosts";
        return call(action, () -> {
            String body = MAPPER.writeValueAsString(Map.of(HOST_IDS_FIELD, hostIds));
            HttpResponse<String> response = sendRequest(WINDOWS_PROFILE_ENROLLED_HOST_COUNT_URL, HTTP_POST, body);
            checkResponse(response, action);
            return requireNode(response.body(), ENROLLED_HOST_COUNT_FIELD).asLong();
        });
    }

    public List<Long> listEnrolledWindowsProfileHostIds(List<Long> hostIds) {
        requireWindowsProfileTenant();
        String action = "read enrolled Windows profile host IDs";
        return call(action, () -> {
            String body = MAPPER.writeValueAsString(Map.of(HOST_IDS_FIELD, hostIds, INCLUDE_HOST_IDS_FIELD, true));
            HttpResponse<String> response = sendRequest(WINDOWS_PROFILE_ENROLLED_HOST_COUNT_URL, HTTP_POST, body);
            checkResponse(response, action);
            return MAPPER.convertValue(requireNode(response.body(), HOST_IDS_FIELD), new TypeReference<>() {});
        });
    }

    private String windowsProfilePath(String profileId) {
        requireWindowsProfileTenant();
        if (profileId == null || !WINDOWS_PROFILE_ID.matcher(profileId).matches()) {
            throw new FleetMdmArgumentException("Invalid Windows MDM profile ID");
        }
        return WINDOWS_PROFILES_URL + "/" + profileId;
    }

    private void requireWindowsProfileTenant() {
        if (tenantId == null || tenantId.isBlank()) {
            throw new FleetMdmArgumentException("Windows MDM profiles require a tenant-pinned Fleet client");
        }
    }

    public OsquerySchemaSearchResponse searchOsquerySchema(OsquerySchemaSearchRequest request) {
        String action = "search Fleet osquery schema";
        return call(action, () -> {
            String path = buildOsquerySchemaSearchPath(request);
            HttpResponse<String> response = sendRequest(path, HTTP_GET, null);
            checkResponse(response, action);
            return MAPPER.readValue(response.body(), OsquerySchemaSearchResponse.class);
        });
    }

    private <T> T getHost(String hostLabel, String url, Class<T> responseType) {
        return call("fetch Fleet host " + hostLabel, () -> {
            HttpRequest request = addHeaders(HttpRequest.newBuilder()
                    .uri(URI.create(url)))
                    .GET()
                    .timeout(Duration.ofSeconds(30))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 401) {
                throw new FleetMdmApiException("Authentication failed. Please check your API token.", response.statusCode(), response.body());
            } else if (response.statusCode() == 404) {
                return null;
            } else if (response.statusCode() != 200) {
                throw new FleetMdmApiException("Failed to fetch host", response.statusCode(), response.body());
            }

            JsonNode responseBody = MAPPER.readTree(response.body());
            JsonNode host = responseBody.path("host");
            return MAPPER.treeToValue(host, responseType);
        });
    }

    /**
     * Search for hosts using the provided query parameters
     * @param searchRequest Search parameters including query string, page, and per_page
     * @return List of matching Host objects
     * @throws FleetMdmApiException if the API returns an error
     * @throws FleetMdmException if the call fails or the thread is interrupted
     */
    public List<Host> searchHosts(HostSearchRequest searchRequest) {
        if (searchRequest == null) {
            throw new FleetMdmArgumentException("Search request cannot be null");
        }

        return call("process host search request", () -> {
            String url = buildSearchUrl(HOSTS_URL, searchRequest);
            HttpRequest request = addHeaders(HttpRequest.newBuilder()
                    .uri(URI.create(url)))
                    .GET()
                    .timeout(Duration.ofSeconds(30))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 401) {
                throw new FleetMdmApiException("Authentication failed. Please check your API token.", response.statusCode(), response.body());
            } else if (response.statusCode() != 200) {
                throw new FleetMdmApiException("Failed to search hosts", response.statusCode(), response.body());
            }

            HostSearchResponse searchResponse = MAPPER.readValue(response.body(), HostSearchResponse.class);
            return searchResponse.getHosts() != null ? searchResponse.getHosts() : new ArrayList<>();
        });
    }

    /**
     * Search for hosts by query string with default pagination
     * @param query Search query (e.g., hostname, UUID, IP address)
     * @return List of matching Host objects
     * @throws FleetMdmApiException if the API returns an error
     * @throws FleetMdmException if the call fails or the thread is interrupted
     */
    public List<Host> searchHosts(String query) {
        return searchHosts(new HostSearchRequest(query));
    }

    /**
     * Search for hosts by query string with custom pagination
     * @param query Search query (e.g., hostname, UUID, IP address)
     * @param page Page number (0-based)
     * @param perPage Number of results per page
     * @return List of matching Host objects
     * @throws FleetMdmApiException if the API returns an error
     * @throws FleetMdmException if the call fails or the thread is interrupted
     */
    public List<Host> searchHosts(String query, Integer page, Integer perPage) {
        return searchHosts(new HostSearchRequest(query, page, perPage));
    }

    public int countHosts(HostSearchRequest searchRequest) {
        return call("count Fleet hosts", () -> {
            HttpRequest request = addHeaders(HttpRequest.newBuilder()
                    .uri(URI.create(buildSearchUrl(HOSTS_COUNT_URL, searchRequest))))
                    .GET()
                    .timeout(Duration.ofSeconds(30))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            checkResponse(response, "count Fleet hosts");
            return requireNode(response.body(), "count").asInt();
        });
    }

    /**
     * Build the search URL with query parameters
     */
    private String buildSearchUrl(String path, HostSearchRequest searchRequest) {
        StringBuilder urlBuilder = new StringBuilder(baseUrl + path);
        List<String> params = new ArrayList<>();

        if (searchRequest.getQuery() != null && !searchRequest.getQuery().trim().isEmpty()) {
            params.add("query=" + URLEncoder.encode(searchRequest.getQuery(), StandardCharsets.UTF_8));
        }

        if (searchRequest.getPage() != null) {
            params.add("page=" + searchRequest.getPage());
        }

        if (searchRequest.getPerPage() != null) {
            params.add("per_page=" + searchRequest.getPerPage());
        }

        if (searchRequest.getOrderKey() != null && !searchRequest.getOrderKey().trim().isEmpty()) {
            params.add("order_key=" + URLEncoder.encode(searchRequest.getOrderKey(), StandardCharsets.UTF_8));
        }

        if (searchRequest.getOrderDirection() != null && !searchRequest.getOrderDirection().trim().isEmpty()) {
            params.add("order_direction=" + URLEncoder.encode(searchRequest.getOrderDirection(), StandardCharsets.UTF_8));
        }

        if (searchRequest.getSoftwareTitleId() != null) {
            params.add("software_title_id=" + searchRequest.getSoftwareTitleId());
        }

        if (searchRequest.getSoftwareVersionId() != null) {
            params.add("software_version_id=" + searchRequest.getSoftwareVersionId());
        }

        if (searchRequest.getCve() != null && !searchRequest.getCve().trim().isEmpty()) {
            params.add("vulnerability=" + URLEncoder.encode(searchRequest.getCve(), StandardCharsets.UTF_8));
        }

        if (searchRequest.isPopulateSoftware()) {
            params.add("populate_software=true");
        }

        if (!params.isEmpty()) {
            urlBuilder.append("?").append(String.join("&", params));
        }

        return urlBuilder.toString();
    }

    /**
     * Run an osquery SQL-like query on a specific host using its numeric ID
     * @param hostId The numeric ID of the host to query
     * @param query The osquery SQL statement to execute
     * @return QueryResult containing the query results or error information
     * @throws FleetMdmApiException if the API returns an error
     * @throws FleetMdmException if the call fails or the thread is interrupted
     */
    public QueryResult runQuery(long hostId, String query) {
        validateQuery(query);

        return call("execute query on host: " + hostId, () -> {
            HttpRequest request = buildRunQueryRequest(hostId, query);
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            checkRunQueryResponse(response, hostId);
            return parseQueryResult(response.body(), query);
        });
    }

    /**
     * Same as {@link #runQuery} but uses non-blocking HTTP and returns a future.
     * Cancelling the future attempts to abort the in-flight request.
     */
    public CompletableFuture<QueryResult> runQueryAsync(long hostId, String query) {
        validateQuery(query);

        try {
            HttpRequest request = buildRunQueryRequest(hostId, query);

            return httpClient
                    .sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .thenApply(response -> {
                        checkRunQueryResponse(response, hostId);
                        try {
                            return parseQueryResult(response.body(), query);
                        } catch (Exception e) {
                            throw new FleetMdmException("Failed to parse query response for host: " + hostId, e);
                        }
                    });
        } catch (Exception e) {
            CompletableFuture<QueryResult> failed = new CompletableFuture<>();
            failed.completeExceptionally(
                    new FleetMdmException("Failed to execute query on host: " + hostId, e));
            return failed;
        }
    }

    private static void validateQuery(String query) {
        if (isBlank(query)) {
            throw new FleetMdmArgumentException("Query cannot be null or empty");
        }
    }

    private static void validateIdentifier(String identifier) {
        if (isBlank(identifier)) {
            throw new FleetMdmArgumentException("Host identifier cannot be null or empty");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private HttpRequest buildRunQueryRequest(long hostId, String query) throws IOException {
        String requestBody = MAPPER.writeValueAsString(
                MAPPER.createObjectNode().put("query", query)
        );

        return addHeaders(HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + HOSTS_URL + "/" + hostId + "/query"))
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .header("Content-Type", "application/json"))
                .timeout(Duration.ofSeconds(90))
                .build();
    }

    private static void checkRunQueryResponse(HttpResponse<String> response, long hostId) {
        if (response.statusCode() == 401) {
            throw new FleetMdmApiException("Authentication failed. Please check your API token.", response.statusCode(), response.body());
        }
        if (response.statusCode() == 404) {
            throw new FleetMdmApiException("Host not found with ID: " + hostId, response.statusCode(), response.body());
        }
        if (response.statusCode() != 200) {
            throw new FleetMdmApiException("Failed to execute query", response.statusCode(), response.body());
        }
    }

    private static QueryResult parseQueryResult(String body, String query) throws IOException {
        QueryResult result = MAPPER.readValue(body, QueryResult.class);
        if (result.getQuery() == null) {
            result.setQuery(query);
        }
        return result;
    }

    /**
     * Get the enroll secret from Fleet MDM
     * @return The enroll secret string or null if not found
     */
    public String getEnrollSecret() {
        return call("process get enroll secret request", () -> {
            HttpRequest request = addHeaders(HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + GET_ENROLL_SECRET_URL)))
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                throw new FleetMdmApiException("Failed to fetch enroll secret", response.statusCode(), response.body());
            }

            JsonNode responseNode = MAPPER.readTree(response.body());
            JsonNode secretsArray = responseNode
                    .path("spec")
                    .path("secrets");

            if (secretsArray.isArray() && !secretsArray.isEmpty()) {
                return secretsArray.get(0).path("secret").asString();
            }

            throw new FleetMdmException("Failed to parse enroll secret: " + response.body());
        });
    }

    /**
     * Get a single query by ID from Fleet MDM
     *
     * @param id Query ID
     * @return Query object or null if not found
     * @throws FleetMdmApiException if the API returns an error
     * @throws FleetMdmException if the call fails or the thread is interrupted
     */
    public Query getQueryById(long id) {
        return call("fetch Fleet query " + id, () -> {
            HttpRequest request = addHeaders(HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + QUERIES_URL + "/" + id)))
                    .GET()
                    .timeout(Duration.ofSeconds(30))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 401) {
                throw new FleetMdmApiException("Authentication failed. Please check your API token.", response.statusCode(), response.body());
            } else if (response.statusCode() == 404) {
                return null; // Query not found
            } else if (response.statusCode() != 200) {
                throw new FleetMdmApiException("Failed to fetch query", response.statusCode(), response.body());
            }

            return MAPPER.treeToValue(MAPPER.readTree(response.body()).path("query"), Query.class);
        });
    }

    /**
     * Get a single policy by ID from Fleet MDM
     *
     * @param id Policy ID
     * @return Policy object or null if not found
     * @throws FleetMdmApiException if the API returns an error
     * @throws FleetMdmException if the call fails or the thread is interrupted
     */
    public Policy getPolicyById(long id) {
        return call("fetch Fleet policy " + id, () -> {
            HttpRequest request = addHeaders(HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + POLICIES_URL + "/" + id)))
                    .GET()
                    .timeout(Duration.ofSeconds(30))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 401) {
                throw new FleetMdmApiException("Authentication failed. Please check your API token.", response.statusCode(), response.body());
            } else if (response.statusCode() == 404) {
                return null; // Policy not found
            } else if (response.statusCode() != 200) {
                throw new FleetMdmApiException("Failed to fetch policy", response.statusCode(), response.body());
            }

            return MAPPER.treeToValue(MAPPER.readTree(response.body()).path("policy"), Policy.class);
        });
    }

    /**
     * Create a global policy.
     */
    public Policy createPolicy(CreatePolicyRequest request) {
        return call("create Fleet policy", () -> {
            HttpResponse<String> response = sendRequest(POLICIES_URL, HTTP_POST, MAPPER.writeValueAsString(request));
            checkResponse(response, "create Fleet policy");
            return MAPPER.treeToValue(requireNode(response.body(), "policy"), Policy.class);
        });
    }

    public SoftwareTitlesResponse listSoftwareTitles(SoftwareTitleRequest request) {
        return call("list Fleet software titles", () -> {
            HttpResponse<String> response = sendRequest(buildSoftwareTitlesQuery(request), HTTP_GET, null);
            checkResponse(response, "list Fleet software titles");
            return MAPPER.readValue(response.body(), SoftwareTitlesResponse.class);
        });
    }

    public SoftwareTitle getSoftwareTitle(long id) {
        return call("get Fleet software title " + id, () -> {
            HttpResponse<String> response = sendRequest(SOFTWARE_TITLES_URL + "/" + id, HTTP_GET, null);
            if (response.statusCode() == 404) {
                return null;
            }
            checkResponse(response, "get Fleet software title");
            return MAPPER.treeToValue(requireNode(response.body(), "software_title"), SoftwareTitle.class);
        });
    }

    public Vulnerability getVulnerability(String cve) {
        return call("get Fleet vulnerability " + cve, () -> {
            HttpResponse<String> response = sendRequest(VULNERABILITY_DETAIL_URL + URLEncoder.encode(cve, StandardCharsets.UTF_8),
                    HTTP_GET, null);
            // 204 = CVE known to Fleet but on none of this tenant's hosts
            if (response.statusCode() == 404 || response.statusCode() == 204) {
                return null;
            }
            checkResponse(response, "get Fleet vulnerability");
            Vulnerability vulnerability = MAPPER.treeToValue(requireNode(response.body(), "vulnerability"), Vulnerability.class);
            vulnerability.setSoftware(MAPPER.convertValue(listNodeOrEmpty(response.body(), "software"),
                    new TypeReference<List<AffectedSoftware>>() { }));
            return vulnerability;
        });
    }

    public FleetSoftware getSoftwareVersion(long id) {
        return call("get Fleet software version " + id, () -> {
            HttpResponse<String> response = sendRequest(SOFTWARE_VERSIONS_URL + id, HTTP_GET, null);
            if (response.statusCode() == 404) {
                return null;
            }
            checkResponse(response, "get Fleet software version");
            return MAPPER.treeToValue(requireNode(response.body(), "software"), FleetSoftware.class);
        });
    }

    private static String buildSoftwareTitlesQuery(SoftwareTitleRequest request) {
        StringBuilder url = new StringBuilder(SOFTWARE_TITLES_URL);
        List<String> params = new ArrayList<>();
        if (request != null) {
            if (request.getPage() != null) {
                params.add("page=" + request.getPage());
            }
            if (request.getPerPage() != null) {
                params.add("per_page=" + request.getPerPage());
            }
            if (request.getQuery() != null && !request.getQuery().isBlank()) {
                params.add("query=" + URLEncoder.encode(request.getQuery(), StandardCharsets.UTF_8));
            }
            if (request.getOrderKey() != null && !request.getOrderKey().isBlank()) {
                params.add("order_key=" + URLEncoder.encode(request.getOrderKey(), StandardCharsets.UTF_8));
            }
            if (request.getOrderDirection() != null && !request.getOrderDirection().isBlank()) {
                params.add("order_direction=" + URLEncoder.encode(request.getOrderDirection(), StandardCharsets.UTF_8));
            }
            if (Boolean.TRUE.equals(request.getVulnerable())) {
                params.add("vulnerable=true");
            }
            if (request.getTeamId() != null) {
                params.add("team_id=" + request.getTeamId());
            }
        }
        if (!params.isEmpty()) {
            url.append("?").append(String.join("&", params));
        }
        return url.toString();
    }

    public VulnerabilitiesResponse listVulnerabilities(int page, int perPage) {
        return listVulnerabilities(VulnerabilityRequest.builder().page(page).perPage(perPage).build());
    }

    public VulnerabilitiesResponse listVulnerabilities(VulnerabilityRequest request) {
        return call("list Fleet vulnerabilities", () -> {
            HttpResponse<String> response = sendRequest(buildVulnerabilitiesQuery(request), HTTP_GET, null);
            checkResponse(response, "list Fleet vulnerabilities");
            return MAPPER.readValue(response.body(), VulnerabilitiesResponse.class);
        });
    }

    private static String buildVulnerabilitiesQuery(VulnerabilityRequest request) {
        StringBuilder url = new StringBuilder(VULNERABILITIES_URL);
        List<String> params = new ArrayList<>();
        if (request != null) {
            if (request.getPage() != null) {
                params.add("page=" + request.getPage());
            }
            if (request.getPerPage() != null) {
                params.add("per_page=" + request.getPerPage());
            }
            if (request.getQuery() != null && !request.getQuery().isBlank()) {
                params.add("query=" + URLEncoder.encode(request.getQuery(), StandardCharsets.UTF_8));
            }
            if (request.getOrderKey() != null && !request.getOrderKey().isBlank()) {
                params.add("order_key=" + URLEncoder.encode(request.getOrderKey(), StandardCharsets.UTF_8));
            }
            if (request.getOrderDirection() != null && !request.getOrderDirection().isBlank()) {
                params.add("order_direction=" + URLEncoder.encode(request.getOrderDirection(), StandardCharsets.UTF_8));
            }
            if (Boolean.TRUE.equals(request.getExploit())) {
                params.add("exploit=true");
            }
            if (request.getTeamId() != null) {
                params.add("team_id=" + request.getTeamId());
            }
        }
        if (!params.isEmpty()) {
            url.append("?").append(String.join("&", params));
        }
        return url.toString();
    }

    public List<Policy> listPolicies() {
        return call("list Fleet policies", () -> {
            HttpResponse<String> response = sendRequest(POLICIES_URL, HTTP_GET, null);
            checkResponse(response, "list Fleet policies");
            return MAPPER.convertValue(
                    listNodeOrEmpty(response.body(), "policies"),
                    MAPPER.getTypeFactory().constructCollectionType(List.class, Policy.class));
        });
    }

    public Policy getPolicy(long policyId) {
        return call("get Fleet policy: " + policyId, () -> {
            HttpResponse<String> response = sendRequest(POLICIES_URL + "/" + policyId, HTTP_GET, null);
            checkResponse(response, "get Fleet policy");
            return MAPPER.treeToValue(requireNode(response.body(), "policy"), Policy.class);
        });
    }

    public Policy updatePolicy(long policyId, UpdatePolicyRequest request) {
        return call("update Fleet policy: " + policyId, () -> {
            HttpResponse<String> response = sendRequest(POLICIES_URL + "/" + policyId, HTTP_PATCH, MAPPER.writeValueAsString(request));
            checkResponse(response, "update Fleet policy");
            return MAPPER.treeToValue(requireNode(response.body(), "policy"), Policy.class);
        });
    }

    public Query createScheduledQuery(CreateScheduledQueryRequest request) {
        return call("create Fleet scheduled query", () -> {
            HttpResponse<String> response = sendRequest(QUERIES_URL, HTTP_POST, MAPPER.writeValueAsString(request));
            checkResponse(response, "create Fleet scheduled query");
            return MAPPER.treeToValue(requireNode(response.body(), "query"), Query.class);
        });
    }

    /**
     * List all scheduled queries (interval > 0), excluding OpenFrame-managed ones.
     */
    public List<Query> listScheduledQueries() {
        return listScheduledQueries(false);
    }

    /**
     * List all scheduled queries (interval > 0).
     * @param includeOpenframeManaged when true, keeps OpenFrame-managed queries in the listing so the
     *        platform can enumerate what it owns (name prefix still identifies ownership).
     */
    public List<Query> listScheduledQueries(boolean includeOpenframeManaged) {
        String path = includeOpenframeManaged ? QUERIES_URL + INCLUDE_MANAGED_QUERY : QUERIES_URL;
        return call("list Fleet scheduled queries", () -> {
            HttpResponse<String> response = sendRequest(path, HTTP_GET, null);
            checkResponse(response, "list Fleet scheduled queries");
            return MAPPER.convertValue(
                    listNodeOrEmpty(response.body(), "queries"),
                    MAPPER.getTypeFactory().constructCollectionType(List.class, Query.class));
        });
    }

    public Query getScheduledQuery(long queryId) {
        return call("get Fleet scheduled query: " + queryId, () -> {
            HttpResponse<String> response = sendRequest(QUERIES_URL + "/" + queryId, HTTP_GET, null);
            checkResponse(response, "get Fleet scheduled query");
            return MAPPER.treeToValue(requireNode(response.body(), "query"), Query.class);
        });
    }

    public Query updateScheduledQuery(long queryId, UpdateScheduledQueryRequest request) {
        return call("update Fleet scheduled query: " + queryId, () -> {
            HttpResponse<String> response = sendRequest(QUERIES_URL + "/" + queryId, HTTP_PATCH, MAPPER.writeValueAsString(request));
            checkResponse(response, "update Fleet scheduled query");
            return MAPPER.treeToValue(requireNode(response.body(), "query"), Query.class);
        });
    }

    public CompletableFuture<Policy> createPolicyAsync(CreatePolicyRequest request) {
        try {
            HttpRequest httpRequest = buildRequest(POLICIES_URL, HTTP_POST, MAPPER.writeValueAsString(request));
            return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .thenApply(response -> {
                        checkResponse(response, "create Fleet policy");
                        try {
                            return MAPPER.treeToValue(requireNode(response.body(), "policy"), Policy.class);
                        } catch (Exception e) {
                            throw new FleetMdmException("Failed to parse create policy response", e);
                        }
                    });
        } catch (Exception e) {
            CompletableFuture<Policy> failed = new CompletableFuture<>();
            failed.completeExceptionally(new FleetMdmException("Failed to create Fleet policy", e));
            return failed;
        }
    }

    public CompletableFuture<List<Policy>> listPoliciesAsync() {
        return listPoliciesAsync(POLICIES_URL);
    }

    public CompletableFuture<List<Policy>> listPoliciesAsync(Long afterId, int perPage) {
        return listPoliciesAsync(POLICIES_URL + pageAfterId(afterId, perPage));
    }

    private CompletableFuture<List<Policy>> listPoliciesAsync(String path) {
        HttpRequest httpRequest = buildRequest(path, HTTP_GET, null);
        return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    checkResponse(response, "list Fleet policies");
                    try {
                        return MAPPER.convertValue(
                                listNodeOrEmpty(response.body(), "policies"),
                                MAPPER.getTypeFactory().constructCollectionType(List.class, Policy.class));
                    } catch (Exception e) {
                        throw new FleetMdmException("Failed to parse list policies response", e);
                    }
                });
    }

    public CompletableFuture<Policy> getPolicyAsync(long policyId) {
        HttpRequest httpRequest = buildRequest(POLICIES_URL + "/" + policyId, HTTP_GET, null);
        return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    checkResponse(response, "get Fleet policy");
                    try {
                        return MAPPER.treeToValue(requireNode(response.body(), "policy"), Policy.class);
                    } catch (Exception e) {
                        throw new FleetMdmException("Failed to parse get policy response", e);
                    }
                });
    }

    public CompletableFuture<Policy> updatePolicyAsync(long policyId, UpdatePolicyRequest request) {
        try {
            HttpRequest httpRequest = buildRequest(POLICIES_URL + "/" + policyId, HTTP_PATCH, MAPPER.writeValueAsString(request));
            return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .thenApply(response -> {
                        checkResponse(response, "update Fleet policy");
                        try {
                            return MAPPER.treeToValue(requireNode(response.body(), "policy"), Policy.class);
                        } catch (Exception e) {
                            throw new FleetMdmException("Failed to parse update policy response", e);
                        }
                    });
        } catch (Exception e) {
            CompletableFuture<Policy> failed = new CompletableFuture<>();
            failed.completeExceptionally(new FleetMdmException("Failed to update Fleet policy: " + policyId, e));
            return failed;
        }
    }

    public CompletableFuture<Query> createScheduledQueryAsync(CreateScheduledQueryRequest request) {
        try {
            HttpRequest httpRequest = buildRequest(QUERIES_URL, HTTP_POST, MAPPER.writeValueAsString(request));
            return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .thenApply(response -> {
                        checkResponse(response, "create Fleet scheduled query");
                        try {
                            return MAPPER.treeToValue(requireNode(response.body(), "query"), Query.class);
                        } catch (Exception e) {
                            throw new FleetMdmException("Failed to parse create scheduled query response", e);
                        }
                    });
        } catch (Exception e) {
            CompletableFuture<Query> failed = new CompletableFuture<>();
            failed.completeExceptionally(new FleetMdmException("Failed to create Fleet scheduled query", e));
            return failed;
        }
    }

    public CompletableFuture<List<Query>> listScheduledQueriesAsync() {
        return listScheduledQueriesAsync(QUERIES_URL);
    }

    // Paged by number: Fleet's query list fails with after, unlike the policy list.
    public CompletableFuture<ScheduledQueriesResponse> listScheduledQueriesPageAsync(int page, int perPage) {
        String path = QUERIES_URL + "?order_key=id&order_direction=asc&page=" + page + "&per_page=" + perPage;
        HttpRequest httpRequest = buildRequest(path, HTTP_GET, null);
        return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    checkResponse(response, "list Fleet scheduled queries");
                    try {
                        return MAPPER.readValue(response.body(), ScheduledQueriesResponse.class);
                    } catch (Exception e) {
                        throw new FleetMdmException("Failed to parse list scheduled queries response", e);
                    }
                });
    }

    private CompletableFuture<List<Query>> listScheduledQueriesAsync(String path) {
        HttpRequest httpRequest = buildRequest(path, HTTP_GET, null);
        return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    checkResponse(response, "list Fleet scheduled queries");
                    try {
                        return MAPPER.convertValue(
                                listNodeOrEmpty(response.body(), "queries"),
                                MAPPER.getTypeFactory().constructCollectionType(List.class, Query.class));
                    } catch (Exception e) {
                        throw new FleetMdmException("Failed to parse list scheduled queries response", e);
                    }
                });
    }

    public CompletableFuture<Query> getScheduledQueryAsync(long queryId) {
        HttpRequest httpRequest = buildRequest(QUERIES_URL + "/" + queryId, HTTP_GET, null);
        return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    checkResponse(response, "get Fleet scheduled query");
                    try {
                        return MAPPER.treeToValue(requireNode(response.body(), "query"), Query.class);
                    } catch (Exception e) {
                        throw new FleetMdmException("Failed to parse get scheduled query response", e);
                    }
                });
    }

    public CompletableFuture<Query> updateScheduledQueryAsync(long queryId, UpdateScheduledQueryRequest request) {
        try {
            HttpRequest httpRequest = buildRequest(QUERIES_URL + "/" + queryId, HTTP_PATCH, MAPPER.writeValueAsString(request));
            return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .thenApply(response -> {
                        checkResponse(response, "update Fleet scheduled query");
                        try {
                            return MAPPER.treeToValue(requireNode(response.body(), "query"), Query.class);
                        } catch (Exception e) {
                            throw new FleetMdmException("Failed to parse update scheduled query response", e);
                        }
                    });
        } catch (Exception e) {
            CompletableFuture<Query> failed = new CompletableFuture<>();
            failed.completeExceptionally(new FleetMdmException("Failed to update Fleet scheduled query: " + queryId, e));
            return failed;
        }
    }

    /**
     * Create a distributed live-query campaign that runs a query (ad-hoc or saved) on the targeted hosts.
     * Returns a campaign descriptor; results are streamed asynchronously over Fleet's live-query websocket.
     */
    public CompletableFuture<LiveQueryCampaign> runLiveQueryAsync(RunLiveQueryRequest request) {
        if (request == null) {
            CompletableFuture<LiveQueryCampaign> failed = new CompletableFuture<>();
            failed.completeExceptionally(new FleetMdmArgumentException("Live query request cannot be null"));
            return failed;
        }
        if ((request.getQuery() == null || request.getQuery().trim().isEmpty()) && request.getQueryId() == null) {
            CompletableFuture<LiveQueryCampaign> failed = new CompletableFuture<>();
            failed.completeExceptionally(new FleetMdmArgumentException("Live query request must specify either query or queryId"));
            return failed;
        }
        try {
            HttpRequest httpRequest = buildRequest(LIVE_QUERY_RUN_URL, HTTP_POST, MAPPER.writeValueAsString(request));
            return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .thenApply(response -> {
                        checkResponse(response, "create Fleet live-query campaign");
                        try {
                            return MAPPER.treeToValue(requireNode(response.body(), "campaign"), LiveQueryCampaign.class);
                        } catch (Exception e) {
                            throw new FleetMdmException("Failed to parse live-query campaign response", e);
                        }
                    });
        } catch (Exception e) {
            CompletableFuture<LiveQueryCampaign> failed = new CompletableFuture<>();
            failed.completeExceptionally(new FleetMdmException("Failed to create Fleet live-query campaign", e));
            return failed;
        }
    }

    /**
     * Assign hosts to a saved query so the query targets them on its scheduled interval.
     * Fleet rejects the whole list with a 400 when one of the hosts does not exist;
     * use {@link #addQueryHostsSkippingUnknown} to assign the rest.
     * @return number of hosts added
     */
    public long addQueryHosts(long queryId, List<Long> hostIds) {
        return modifyQueryHosts(queryId, hostIds, HTTP_POST, "added");
    }

    /**
     * Assign the hosts that exist to a saved query and report the ones Fleet does not know,
     * another tenant's hosts included. A Fleet without skip_unknown support ignores the field
     * and rejects the list as {@link #addQueryHosts} does.
     */
    public AddQueryHostsResult addQueryHostsSkippingUnknown(long queryId, List<Long> hostIds) {
        ObjectNode payload = MAPPER.createObjectNode().put(SKIP_UNKNOWN_FIELD, true);
        return sendQueryHosts(queryId, hostIds, HTTP_POST, payload,
                body -> MAPPER.readValue(body, AddQueryHostsResult.class));
    }

    /**
     * Unassign hosts from a saved query.
     * @return number of hosts removed
     */
    public long removeQueryHosts(long queryId, List<Long> hostIds) {
        return modifyQueryHosts(queryId, hostIds, HTTP_DELETE, "removed");
    }

    /**
     * Delete a saved (scheduled) query by ID. Equivalent to DELETE /api/v1/fleet/queries/id/{id}.
     */
    public void deleteScheduledQuery(long queryId) {
        String action = "delete Fleet scheduled query: " + queryId;
        try {
            HttpResponse<String> response = sendRequest(QUERIES_URL + "/id/" + queryId, HTTP_DELETE, null);
            checkResponse(response, action);
        } catch (FleetMdmApiException e) {
            throw e;
        } catch (Exception e) {
            throw new FleetMdmException("Failed to " + action, e);
        }
    }

    private long modifyQueryHosts(long queryId, List<Long> hostIds, String method, String responseField) {
        return sendQueryHosts(queryId, hostIds, method, MAPPER.createObjectNode(), body -> {
            JsonNode count = MAPPER.readTree(body).get(responseField);
            return count != null && count.canConvertToLong() ? count.asLong() : 0L;
        });
    }

    private <T> T sendQueryHosts(long queryId, List<Long> hostIds, String method, ObjectNode payload,
                                 ResponseParser<T> parser) {
        if (hostIds == null || hostIds.isEmpty()) {
            throw new FleetMdmArgumentException("hostIds must not be empty");
        }
        String path = QUERIES_URL + "/" + queryId + "/hosts";
        String action = hostAssignmentAction(method).prefix() + "Fleet query (queryId=" + queryId + ")";
        try {
            payload.set(HOST_IDS_FIELD, MAPPER.valueToTree(hostIds));
            HttpResponse<String> response = sendRequest(path, method, MAPPER.writeValueAsString(payload));
            checkResponse(response, action);
            return parser.parse(response.body());
        } catch (FleetMdmApiException e) {
            throw e;
        } catch (Exception e) {
            throw new FleetMdmException("Failed to " + action, e);
        }
    }

    @FunctionalInterface
    private interface ResponseParser<T> {
        T parse(String body) throws Exception;
    }

    /**
     * Assign hosts to a saved query so the query targets them on its scheduled interval.
     * @return number of hosts added
     */
    public CompletableFuture<Long> addQueryHostsAsync(long queryId, List<Long> hostIds) {
        return modifyQueryHostsAsync(queryId, hostIds, HTTP_POST, "added");
    }

    /**
     * Unassign hosts from a saved query.
     * @return number of hosts removed
     */
    public CompletableFuture<Long> removeQueryHostsAsync(long queryId, List<Long> hostIds) {
        return modifyQueryHostsAsync(queryId, hostIds, HTTP_DELETE, "removed");
    }

    /**
     * Assign hosts to a global policy.
     * @return number of hosts added
     */
    public CompletableFuture<Long> addPolicyHostsAsync(long policyId, List<Long> hostIds) {
        return modifyPolicyHostsAsync(policyId, hostIds, HTTP_POST, "added");
    }

    /**
     * Unassign hosts from a global policy.
     * @return number of hosts removed
     */
    public CompletableFuture<Long> removePolicyHostsAsync(long policyId, List<Long> hostIds) {
        return modifyPolicyHostsAsync(policyId, hostIds, HTTP_DELETE, "removed");
    }

    /**
     * Delete a saved (scheduled) query by ID. Equivalent to DELETE /api/v1/fleet/queries/id/{id}.
     */
    public CompletableFuture<Void> deleteScheduledQueryAsync(long queryId) {
        HttpRequest httpRequest = buildRequest(QUERIES_URL + "/id/" + queryId, HTTP_DELETE, null);
        return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    checkResponse(response, "delete Fleet scheduled query: " + queryId);
                    return null;
                });
    }

    /**
     * Delete a global policy by ID. Uses Fleet's batch delete endpoint with a single-element list.
     */
    public CompletableFuture<Void> deletePolicyAsync(long policyId) {
        try {
            String body = MAPPER.writeValueAsString(MAPPER.createObjectNode()
                    .set("ids", MAPPER.createArrayNode().add(policyId)));
            HttpRequest httpRequest = buildRequest(POLICIES_DELETE_URL, HTTP_POST, body);
            return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .thenApply(response -> {
                        checkResponse(response, "delete Fleet policy: " + policyId);
                        return null;
                    });
        } catch (Exception e) {
            CompletableFuture<Void> failed = new CompletableFuture<>();
            failed.completeExceptionally(new FleetMdmException("Failed to delete Fleet policy: " + policyId, e));
            return failed;
        }
    }

    private CompletableFuture<Long> modifyQueryHostsAsync(long queryId, List<Long> hostIds, String method, String responseField) {
        return modifyAssociationAsync(QUERIES_URL + "/" + queryId + "/hosts", hostIds, method, responseField,
                "Fleet query hosts (queryId=" + queryId + ")");
    }

    private CompletableFuture<Long> modifyPolicyHostsAsync(long policyId, List<Long> hostIds, String method, String responseField) {
        return modifyAssociationAsync("/api/v1/fleet/policies/" + policyId + "/hosts", hostIds, method, responseField,
                "Fleet policy hosts (policyId=" + policyId + ")");
    }

    private CompletableFuture<Long> modifyAssociationAsync(String path, List<Long> hostIds, String method, String responseField, String contextLabel) {
        if (hostIds == null || hostIds.isEmpty()) {
            CompletableFuture<Long> failed = new CompletableFuture<>();
            failed.completeExceptionally(new FleetMdmArgumentException("hostIds must not be empty"));
            return failed;
        }
        HostAssignmentAction modification = hostAssignmentAction(method);
        try {
            String body = MAPPER.writeValueAsString(MAPPER.createObjectNode()
                    .set(HOST_IDS_FIELD, MAPPER.valueToTree(hostIds)));
            HttpRequest httpRequest = buildRequest(path, method, body);
            String action = modification.prefix() + contextLabel;
            return httpClient.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .thenApply(response -> {
                        checkResponse(response, action);
                        try {
                            JsonNode root = MAPPER.readTree(response.body());
                            JsonNode count = root.get(responseField);
                            return count != null && count.canConvertToLong() ? count.asLong() : 0L;
                        } catch (Exception e) {
                            throw new FleetMdmException("Failed to parse response for " + action, e);
                        }
                    });
        } catch (Exception e) {
            return CompletableFuture.failedFuture(new FleetMdmException(
                    "Failed to " + modification.verb() + " hosts on " + contextLabel, e));
        }
    }

    private static HostAssignmentAction hostAssignmentAction(String method) {
        return HTTP_POST.equals(method) ? ASSIGN_HOSTS : REMOVE_HOSTS;
    }

    private String buildOsquerySchemaSearchPath(OsquerySchemaSearchRequest request) {
        String encodedQuery = URLEncoder.encode(request.getQuery(), StandardCharsets.UTF_8);
        List<String> parameters = new ArrayList<>();
        parameters.add("query=" + encodedQuery);
        if (request.getPlatform() != null && !request.getPlatform().isBlank()) {
            String encodedPlatform = URLEncoder.encode(request.getPlatform(), StandardCharsets.UTF_8);
            parameters.add("platform=" + encodedPlatform);
        }
        if (request.getLimit() != null) {
            parameters.add("limit=" + request.getLimit());
        }
        return OSQUERY_SCHEMA_SEARCH_URL + "?" + String.join("&", parameters);
    }

    private HttpRequest buildRequest(String path, String method, String body) {
        HttpRequest.Builder builder = addHeaders(HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .header("Content-Type", "application/json"))
                .timeout(Duration.ofSeconds(30));
        switch (method) {
            case HTTP_POST  -> builder.POST(jsonBody(body));
            case HTTP_PUT   -> builder.PUT(jsonBody(body));
            case HTTP_PATCH -> builder.method(HTTP_PATCH, jsonBody(body));
            case HTTP_DELETE -> {
                if (body == null) {
                    builder.DELETE();
                } else {
                    builder.method(HTTP_DELETE, HttpRequest.BodyPublishers.ofString(body));
                }
            }
            default      -> builder.GET();
        }
        return builder.build();
    }

    private static HttpRequest.BodyPublisher jsonBody(String body) {
        return HttpRequest.BodyPublishers.ofString(body == null ? EMPTY_REQUEST_BODY : body);
    }

    private HttpResponse<String> sendRequest(String path, String method, String body) throws IOException, InterruptedException {
        return httpClient.send(buildRequest(path, method, body), HttpResponse.BodyHandlers.ofString());
    }

    private static void checkResponse(HttpResponse<String> response, String action) {
        if (isSuccessful(response)) {
            return;
        }
        String body = response.body() == null ? "" : response.body().trim();
        throw new FleetMdmApiException(action + " failed with HTTP " + response.statusCode()
                + (body.isEmpty() ? "" : ": " + body), response.statusCode(), body, reasonOf(body));
    }

    private static boolean isSuccessful(HttpResponse<String> response) {
        int status = response.statusCode();
        return status >= HTTP_SUCCESS_FROM && status < HTTP_SUCCESS_UNTIL;
    }

    private static String reasonOf(String body) {
        try {
            JsonNode root = MAPPER.readTree(body);
            String reason = root.path("errors").path(0).path("reason").asString("");
            return reason.isBlank() ? root.path("message").asString(null) : reason;
        } catch (Exception e) {
            return null;
        }
    }

    private static JsonNode listNodeOrEmpty(String responseBody, String fieldName) throws IOException {
        JsonNode root = MAPPER.readTree(responseBody);
        JsonNode node = root.get(fieldName);
        if (node == null || node.isNull()) {
            return MAPPER.createArrayNode();
        }
        return node;
    }

    private static JsonNode requireNode(String responseBody, String fieldName) throws IOException {
        JsonNode root = MAPPER.readTree(responseBody);
        JsonNode node = root.get(fieldName);
        if (node == null || node.isNull()) {
            throw new FleetMdmException("Fleet response missing field \"" + fieldName + "\". Body: " + responseBody);
        }
        return node;
    }

    // Fleet applies "after" only together with an order key.
    private static String pageAfterId(Long afterId, int perPage) {
        String page = "?order_key=id&order_direction=asc&per_page=" + perPage;
        return afterId == null ? page : page + "&after=" + afterId;
    }

    private HttpRequest.Builder addHeaders(HttpRequest.Builder builder) {
        builder
                .header("Authorization", "Bearer " + apiToken)
                .header("Accept", "application/json");
        if (tenantId != null && !tenantId.isBlank()) {
            builder.header(TENANT_ID_HEADER, tenantId);
        }
        return builder;
    }

    /**
     * Body of a Fleet API call. It may throw checked exceptions so the call sites keep plain
     * request/parse code and the wrapping lives in exactly one place.
     */
    @FunctionalInterface
    private interface FleetCall<T> {
        T execute() throws Exception;
    }

    public record DiskEncryptionHosts(long hosts, long added, long lifted) {
    }

    /** A configuration profile saved on the pinned Fleet team. */
    public record WindowsProfile(
            @JsonProperty(PROFILE_UUID_FIELD) String profileUuid,
            @JsonProperty(PROFILE_NAME_FIELD) String name,
            @JsonProperty(PROFILE_SYNCML_FIELD) String syncml
    ) {
    }

    /** A recipient's latest status in the pinned Fleet team. */
    public record WindowsProfileHostStatus(
            @JsonProperty(PROFILE_HOST_ID_FIELD) long hostId,
            @JsonProperty(PROFILE_HOST_UUID_FIELD) String hostUuid,
            @JsonProperty(PROFILE_STATUS_FIELD) String status,
            @JsonProperty(PROFILE_DETAIL_FIELD) String detail
    ) {
    }

    private record HostAssignmentAction(String verb, String prefix) {
    }
}
