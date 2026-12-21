package com.ht.robotvacuum.service;

import com.ht.robotvacuum.dto.response.*;
import com.ht.robotvacuum.mapper.UserMapper;
import org.springframework.security.core.Authentication;
import com.ht.robotvacuum.exception.DuplicateResourceException;
import com.ht.robotvacuum.exception.ResourceInUseException;
import com.ht.robotvacuum.exception.ResourceNotFoundException;
import com.ht.robotvacuum.model.User;
import com.ht.robotvacuum.model.enums.Role;
import com.ht.robotvacuum.repository.RobotRepository;
import com.ht.robotvacuum.repository.UserRepository;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

@Service
@Validated
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final RobotRepository robotRepository;
    private final ServiceValidation validation;
    private final AccessUtil access;
    private final UserMapper mapper;

    @Transactional
    public User create(@NotNull User user) {
        validation.requireNewId(user.getId());
        User created = new User();
        created.setName(user.getName());
        created.setUsername(user.getUsername());
        created.setPassword(user.getPassword());
        created.setRole(Role.USER);
        validation.validate(created);
        if (userRepository.existsByUsername(created.getUsername())) {
            throw new DuplicateResourceException("Username is already in use");
        }
        return userRepository.save(created);
    }

    public User getById(@Positive long id) {
        return findUser(id);
    }

    public Page<User> getAll(@NotNull Pageable pageable) {
        return userRepository.findAll(pageable);
    }

    // These overloads keep authorization, persistence and DTO mapping in one transaction.
    @Transactional
    public ResCreateUserDTO create(@NotNull User input, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        access.requireAdmin(actor);
        return mapper.toCreate(this.create(input));
    }

    public ResGetUserDTO getById(@Positive long id, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        if (!actor.isAdmin() && actor.id() != id) {
            throw new ResourceNotFoundException("User", id);
        }
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", id));
        return mapper.toGet(user);
    }

    public ResPageDTO<ResGetUserDTO> getAll(@NotNull Pageable pageable, String query,
                                           Authentication authentication) {
        access.requireAdmin(access.getActorFromToken(authentication));
        Page<User> page;
        if (query == null || query.isBlank()) {
            page = this.getAll(pageable);
        } else {
            page = searchByNameOrId(query.strip(), pageable);
        }
        return ResPageDTO.from(page.map(mapper::toGet));
    }

    public ResGetAdminSummaryDTO getAdminSummary(Authentication authentication) {
        access.requireAdmin(access.getActorFromToken(authentication));
        return new ResGetAdminSummaryDTO(userRepository.count(), robotRepository.count());
    }

    @Transactional
    public ResUpdateUserDTO update(@NotNull User input, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        long id = input.getId();
        validation.requirePositiveId(id, "User id");
        if (!actor.isAdmin() && actor.id() != id) {
            throw new ResourceNotFoundException("User", id);
        }
        User existing = userRepository.findLockedById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", id));
        User candidate = new User();
        candidate.setName(input.getName());
        candidate.setUsername(input.getUsername());
        candidate.setPassword(existing.getPassword());
        candidate.setRole(existing.getRole());
        validation.validate(candidate);
        if (userRepository.existsByUsernameAndIdNot(candidate.getUsername(), existing.getId())) {
            throw new DuplicateResourceException("Username is already in use");
        }
        existing.setName(candidate.getName());
        existing.setUsername(candidate.getUsername());
        return mapper.toUpdate(userRepository.save(existing));
    }

    @Transactional
    public void deleteById(@Positive long id, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        access.requireAdmin(actor);
        User user = userRepository.findLockedById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", id));
        if (robotRepository.existsByUserId(id)) {
            throw new ResourceInUseException("Cannot delete a user that still has robots");
        }
        userRepository.delete(user);
    }

    private Page<User> searchByNameOrId(String keyword, Pageable pageable) {
        long id;
        try {
            id = Long.parseLong(keyword);
        } catch (NumberFormatException ignored) {
            return userRepository.findByNameContainingIgnoreCase(keyword, pageable);
        }
        return userRepository.findByIdOrNameContainingIgnoreCase(id, keyword, pageable);
    }

    private User findUser(long id) {
        validation.requirePositiveId(id, "User id");
        return userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", id));
    }
}
