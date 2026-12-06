package com.rpb.reservation.platform.api;

import com.rpb.reservation.platform.application.CkerpRegistrationService;

public record PlatformCkerpRegistrationResponse(String state, String tenantCode, String tenantName) {
    static PlatformCkerpRegistrationResponse from(CkerpRegistrationService.Status status) {
        return new PlatformCkerpRegistrationResponse(status.state().name(), status.tenantCode(), status.tenantName());
    }
}
