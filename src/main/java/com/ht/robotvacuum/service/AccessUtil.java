package com.ht.robotvacuum.service;

import com.ht.robotvacuum.exception.ResourceNotFoundException;
import com.ht.robotvacuum.model.Robot;
import com.ht.robotvacuum.repository.UserRepository;
import com.ht.robotvacuum.security.SecurityUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class AccessUtil {

    private final SecurityUtil securityUtil;
    private final UserRepository users;

    record Actor(long id, boolean isAdmin) {
    }

    Actor getActorFromToken(Authentication authentication) {
        long id = securityUtil.getIdFromToken(authentication);
        boolean isAdmin = authentication.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"));
        if (!isAdmin && authentication.getAuthorities().stream()
                .noneMatch(authority -> authority.getAuthority().equals("ROLE_USER"))) {
            throw new AccessDeniedException("Access denied");
        }
        if (!users.existsById(id)) {
            throw new BadCredentialsException("Account no longer exists");
        }
        return new Actor(id, isAdmin);
    }

    void requireAdmin(Actor actor) {
        if (!actor.isAdmin()) {
            throw new AccessDeniedException("Access denied");
        }
    }

    void ownsRobot(Actor actor, Robot robot) {
        if (!actor.isAdmin() && (robot.getUser() == null || robot.getUser().getId() != actor.id())) {
            throw new ResourceNotFoundException("Robot", robot.getId());
        }
    }
}
