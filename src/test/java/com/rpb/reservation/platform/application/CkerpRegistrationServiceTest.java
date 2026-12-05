package com.rpb.reservation.platform.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class CkerpRegistrationServiceTest {
    private static final UUID ID = UUID.fromString("10000000-0000-0000-0000-000000000983");
    private static final String PATH = "/api/v1/platform/ckerp/registrations/" + ID;
    private static final String TOKEN = "synthetic-registration-key";
    private static final String TENANT_NAME = "登记联测租户";
    private static final String CODE = "9007199254740993";
    private static final String REGISTRATION = """
        {"platformTenantId":"%s","tenantCode":"%s","tenantName":"%s"}
        """.formatted(ID, CODE, TENANT_NAME);

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void usesExactStoredIdentityForRegistrationAndReplay() throws Exception {
        AtomicReference<String> seenPayload = new AtomicReference<>();
        AtomicReference<String> seenAuthorization = new AtomicReference<>();
        AtomicInteger submissions = new AtomicInteger();
        startServer();
        server.createContext(PATH, exchange -> {
            seenAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            if (exchange.getRequestMethod().equals("PUT")) {
                seenPayload.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                String outcome = submissions.incrementAndGet() == 1 ? "REGISTERED" : "REPLAY";
                send(exchange, 200, """
                    {"outcome":"%s","registration":%s}
                    """.formatted(outcome, REGISTRATION));
            } else if (submissions.get() == 0) {
                send(exchange, 404, """
                    {"code":"PLATFORM_TENANT_NOT_FOUND","message":"Not Found"}
                    """);
            } else {
                send(exchange, 200, REGISTRATION);
            }
        });

        var bridge = bridge();
        var tenant = tenant(CODE);
        assertThat(bridge.status(tenant).state()).isEqualTo(CkerpRegistrationService.State.UNREGISTERED);
        var registered = bridge.register(tenant);
        assertThat(registered.state()).isEqualTo(CkerpRegistrationService.State.REGISTERED);
        assertThat(bridge.register(tenant)).isEqualTo(registered);
        assertThat(bridge.status(tenant)).isEqualTo(registered);
        assertThat(seenAuthorization.get()).isEqualTo("Bearer " + TOKEN);
        assertThat(new ObjectMapper().readTree(seenPayload.get())).isEqualTo(new ObjectMapper().readTree("""
            {"tenantCode":"9007199254740993","tenantName":"登记联测租户"}
            """));
        assertThat(submissions.get()).isEqualTo(2);
    }

    @Test
    void doesNotFollowRedirectsOrConfuseAnUnknownEndpointWithAnUnregisteredTenant() throws Exception {
        AtomicInteger redirectedRequests = new AtomicInteger();
        startServer();
        server.createContext(PATH, exchange -> {
            if (exchange.getRequestMethod().equals("PUT")) {
                exchange.getResponseHeaders().add("Location", "/redirect");
                send(exchange, 307, "");
            } else {
                send(exchange, 404, "{}");
            }
        });
        server.createContext("/redirect", exchange -> {
            redirectedRequests.incrementAndGet();
            send(exchange, 200, REGISTRATION);
        });

        var bridge = bridge();
        assertFailure(PlatformTenantServiceErrorCode.CKERP_REGISTRATION_UNAVAILABLE,
            () -> bridge.status(tenant(CODE)));
        assertFailure(PlatformTenantServiceErrorCode.CKERP_REGISTRATION_UNAVAILABLE,
            () -> bridge.register(tenant(CODE)));
        assertThat(redirectedRequests.get()).isZero();
    }

    @Test
    void rejectsUpstreamIdentityConflictAndInvalidRecord() throws Exception {
        startServer();
        server.createContext(PATH, exchange -> send(exchange, 409, """
            {"code":"PLATFORM_CODE_EXISTS"}
            """));

        var bridge = bridge();
        assertFailure(PlatformTenantServiceErrorCode.CKERP_REGISTRATION_INVALID,
            () -> bridge.register(tenant("0" + CODE)));
        assertFailure(PlatformTenantServiceErrorCode.CKERP_REGISTRATION_CONFLICT,
            () -> bridge.register(tenant(CODE)));
    }

    @Test
    void disabledAndUnsafeConfigurationHaveDistinctErrors() {
        assertFailure(PlatformTenantServiceErrorCode.CKERP_REGISTRATION_DISABLED,
            () -> new CkerpRegistrationService(new ObjectMapper(), "", "").status(tenant(CODE)));
        assertFailure(PlatformTenantServiceErrorCode.CKERP_REGISTRATION_UNAVAILABLE,
            () -> new CkerpRegistrationService(new ObjectMapper(), "http://example.com", TOKEN)
                .status(tenant(CODE)));
    }

    private CkerpRegistrationService bridge() {
        return new CkerpRegistrationService(new ObjectMapper(), "http://127.0.0.1:" + server.getAddress().getPort(),
            TOKEN);
    }

    private void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
    }

    private static PlatformTenant tenant(String code) {
        return new PlatformTenant(ID, code, TENANT_NAME, "active", "zh-CN", null, null, null, null, null, null, null);
    }

    private static void send(HttpExchange exchange, int status, String response) throws IOException {
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        try (exchange) {
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private static void assertFailure(PlatformTenantServiceErrorCode code, Runnable action) {
        assertThatExceptionOfType(PlatformTenantServiceException.class)
            .isThrownBy(action::run)
            .withMessage(code.name());
    }
}
