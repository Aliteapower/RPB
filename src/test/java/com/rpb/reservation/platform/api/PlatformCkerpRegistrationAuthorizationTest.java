package com.rpb.reservation.platform.api;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rpb.reservation.platform.application.CkerpRegistrationService;
import com.rpb.reservation.platform.application.PlatformTenantService;
import com.rpb.reservation.platform.application.PlatformTenantStructureService;
import com.rpb.reservation.walkin.api.CurrentActor;
import com.rpb.reservation.walkin.api.CurrentActorProvider;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class PlatformCkerpRegistrationAuthorizationTest {
    private static final UUID TENANT_ID = UUID.fromString("10000000-0000-0000-0000-000000000983");
    private static final UUID ACTOR_ID = UUID.fromString("30000000-0000-0000-0000-000000000901");
    private static final String ROUTE = "/api/v1/platform/tenants/{tenantId}/ckerp-registration";

    @Test
    void bothMethodsRequirePlatformRoleAndTenantManagementPermission() throws Exception {
        var tenantService = mock(PlatformTenantService.class);
        var registration = mock(CkerpRegistrationService.class);
        var currentActor = mock(CurrentActorProvider.class);
        var controller = new PlatformTenantController(tenantService, mock(PlatformTenantStructureService.class),
            registration, currentActor);
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();

        when(currentActor.currentActor()).thenReturn(Optional.empty());
        mvc.perform(get(ROUTE, TENANT_ID)).andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));
        mvc.perform(put(ROUTE, TENANT_ID)).andExpect(status().isUnauthorized());

        when(currentActor.currentActor()).thenReturn(Optional.of(new CurrentActor(
            TENANT_ID, ACTOR_ID, "tenant_admin", Set.of("tenant_admin"), Set.of("platform.tenant.manage"), Set.of()
        )));
        mvc.perform(get(ROUTE, TENANT_ID)).andExpect(status().isForbidden());
        mvc.perform(put(ROUTE, TENANT_ID)).andExpect(status().isForbidden());

        when(currentActor.currentActor()).thenReturn(Optional.of(new CurrentActor(
            TENANT_ID, ACTOR_ID, "platform_admin", Set.of("platform_admin"), Set.of(), Set.of()
        )));
        mvc.perform(get(ROUTE, TENANT_ID)).andExpect(status().isForbidden());
        mvc.perform(put(ROUTE, TENANT_ID)).andExpect(status().isForbidden());

        verifyNoInteractions(tenantService, registration);
    }
}
