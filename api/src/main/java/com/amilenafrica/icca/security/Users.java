package com.amilenafrica.icca.security;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

public final class Users {
    private Users() {}

    public static CurrentUser current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof IccaAuthentication a) return a.getUser();
        throw new AccessDeniedException("Not authenticated");
    }

    public static void require(String permission) {
        if (!current().can(permission)) throw new AccessDeniedException("Missing permission " + permission);
    }
}
