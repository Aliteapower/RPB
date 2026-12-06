package com.rpb.reservation.platform.application;

import static com.rpb.reservation.platform.application.PlatformTenantServiceErrorCode.CKERP_REGISTRATION_CONFLICT;
import static com.rpb.reservation.platform.application.PlatformTenantServiceErrorCode.CKERP_REGISTRATION_DISABLED;
import static com.rpb.reservation.platform.application.PlatformTenantServiceErrorCode.CKERP_REGISTRATION_INVALID;
import static com.rpb.reservation.platform.application.PlatformTenantServiceErrorCode.CKERP_REGISTRATION_UNAVAILABLE;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class CkerpRegistrationService {
    public enum State { UNREGISTERED, REGISTERED }
    public record Status(State state, String tenantCode, String tenantName) {}
    private record RegistrationInput(String tenantCode, String tenantName) {}

    private static final Pattern TENANT_CODE = Pattern.compile("[1-9][0-9]{0,18}");
    private static final String REGISTRATION_PATH = "/api/v1/platform/ckerp/registrations/";
    private static final Set<String> LOOPBACK_HOSTS = Set.of("127.0.0.1", "[::1]", "localhost");
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private final ObjectMapper json;
    private final HttpClient http;
    private final String baseUrl;
    private final String token;

    public CkerpRegistrationService(
        ObjectMapper json,
        @Value("${RPB_CKERP_REGISTRATION_BASE_URL:}") String baseUrl,
        @Value("${RPB_CKERP_REGISTRATION_TOKEN:}") String token
    ) {
        this.json = json;
        this.baseUrl = baseUrl.strip();
        this.token = token.strip();
        this.http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    public Status status(PlatformTenant tenant) {
        return request(tenant, false);
    }

    public Status register(PlatformTenant tenant) {
        return request(tenant, true);
    }

    private Status request(PlatformTenant tenant, boolean write) {
        URI endpoint = endpoint(tenant);
        if (tenant.deleted() || tenant.tenantCode() == null || !TENANT_CODE.matcher(tenant.tenantCode()).matches()
            || tenant.displayName() == null || tenant.displayName().isBlank() || tenant.displayName().length() > 120) {
            throw new PlatformTenantServiceException(CKERP_REGISTRATION_INVALID);
        }
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(endpoint)
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json");
            if (write) {
                String body = json.writeValueAsString(new RegistrationInput(tenant.tenantCode(), tenant.displayName()));
                request.header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body));
            }
            return readResponse(tenant, write, send(request.build()));
        } catch (JsonProcessingException | IllegalArgumentException failure) {
            throw new PlatformTenantServiceException(CKERP_REGISTRATION_UNAVAILABLE);
        }
    }

    private HttpResponse<String> send(HttpRequest request) {
        var response = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try {
            return response.get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException failure) {
            response.cancel(true);
            Thread.currentThread().interrupt();
            throw new PlatformTenantServiceException(CKERP_REGISTRATION_UNAVAILABLE);
        } catch (ExecutionException | TimeoutException failure) {
            response.cancel(true);
            throw new PlatformTenantServiceException(CKERP_REGISTRATION_UNAVAILABLE);
        }
    }

    private Status readResponse(PlatformTenant tenant, boolean write, HttpResponse<String> response)
        throws JsonProcessingException {
        if (!write && response.statusCode() == 404
            && json.readTree(response.body()).path("code").asText().equals("PLATFORM_TENANT_NOT_FOUND")) {
            return new Status(State.UNREGISTERED, tenant.tenantCode(), tenant.displayName());
        }
        if (write && response.statusCode() == 409) {
            throw new PlatformTenantServiceException(CKERP_REGISTRATION_CONFLICT);
        }
        if (write && response.statusCode() == 400) {
            throw new PlatformTenantServiceException(CKERP_REGISTRATION_INVALID);
        }
        if (response.statusCode() != 200) {
            throw new PlatformTenantServiceException(CKERP_REGISTRATION_UNAVAILABLE);
        }
        JsonNode body = json.readTree(response.body());
        if (write && !Set.of("REGISTERED", "REPLAY").contains(body.path("outcome").asText())) {
            throw new PlatformTenantServiceException(CKERP_REGISTRATION_UNAVAILABLE);
        }
        JsonNode registration = write ? body.path("registration") : body;
        String tenantName = registration.path("tenantName").textValue();
        if (!tenant.id().toString().equals(registration.path("platformTenantId").textValue())
            || !tenant.tenantCode().equals(registration.path("tenantCode").textValue())
            || tenantName == null || tenantName.isBlank()
            || (write && !tenant.displayName().strip().equals(tenantName))) {
            throw new PlatformTenantServiceException(CKERP_REGISTRATION_UNAVAILABLE);
        }
        return new Status(State.REGISTERED, tenant.tenantCode(), tenantName);
    }

    private URI endpoint(PlatformTenant tenant) {
        if (baseUrl.isBlank() && token.isBlank()) {
            throw new PlatformTenantServiceException(CKERP_REGISTRATION_DISABLED);
        }
        try {
            URI origin = URI.create(baseUrl);
            String host = origin.getHost();
            boolean secure = "https".equals(origin.getScheme())
                || ("http".equals(origin.getScheme()) && host != null && LOOPBACK_HOSTS.contains(host));
            if (secure && host != null && origin.getUserInfo() == null && origin.getQuery() == null
                && origin.getFragment() == null && Set.of("", "/").contains(origin.getPath()) && !token.isBlank()) {
                return origin.resolve(REGISTRATION_PATH + tenant.id());
            }
        } catch (IllegalArgumentException failure) {
            throw new PlatformTenantServiceException(CKERP_REGISTRATION_UNAVAILABLE);
        }
        throw new PlatformTenantServiceException(CKERP_REGISTRATION_UNAVAILABLE);
    }
}
