package com.sidhant.fraudmanagement.security;

import java.security.Principal;

public record AuthenticatedUser(Long id, String email, String sessionId) implements Principal {

    @Override
    public String getName() {
        return email;
    }
}
