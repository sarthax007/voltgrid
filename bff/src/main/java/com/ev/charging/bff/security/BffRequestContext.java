package com.ev.charging.bff.security;

import com.ev.charging.bff.security.BffJwtService.BffPrincipal;

public record BffRequestContext(
        BffPrincipal principal,
        String bearerToken,
        String internalToken,
        String traceId,
        String idempotencyKey) {
}
