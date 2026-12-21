package com.ht.robotvacuum.service;

import com.ht.robotvacuum.dto.response.*;
import com.ht.robotvacuum.dto.request.ReqPairRobotDTO;
import com.ht.robotvacuum.exception.RobotPairingException;
import com.ht.robotvacuum.mapper.RobotMapper;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.AccessDeniedException;
import com.ht.robotvacuum.exception.DuplicateResourceException;
import com.ht.robotvacuum.exception.ResourceInUseException;
import com.ht.robotvacuum.exception.ResourceNotFoundException;
import com.ht.robotvacuum.model.Robot;
import com.ht.robotvacuum.model.User;
import com.ht.robotvacuum.repository.AlertRepository;
import com.ht.robotvacuum.repository.RobotRepository;
import com.ht.robotvacuum.repository.TaskRepository;
import com.ht.robotvacuum.repository.UserRepository;
import com.ht.robotvacuum.repository.ScheduleRepository;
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
public class RobotService {

    private final RobotRepository robotRepository;
    private final UserRepository userRepository;
    private final TaskRepository taskRepository;
    private final AlertRepository alertRepository;
    private final ScheduleRepository scheduleRepository;
    private final ServiceValidation validation;
    private final AccessUtil access;
    private final RobotMapper mapper;

    @Transactional
    public ResCreateRobotDTO create(@NotNull Robot robot, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        access.requireAdmin(actor);

        return mapper.toCreate(robotRepository.save(robot));
    }

    public Robot getById(@Positive long id) {
        return findRobot(id);
    }

    @Transactional
    public Robot getLockedById(long id) {
        validation.requirePositiveId(id, "Robot id");
        return robotRepository.findLockedById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Robot", id));
    }

    public Page<Robot> getAll(@NotNull Pageable pageable) {
        return robotRepository.findAll(pageable);
    }

    public Page<Robot> getByUserId(@Positive long userId, @NotNull Pageable pageable) {
        if (!userRepository.existsById(userId)) {
            throw new ResourceNotFoundException("User", userId);
        }
        return robotRepository.findByUserId(userId, pageable);
    }

    @Transactional
    public ResGetRobotDTO pair(@NotNull ReqPairRobotDTO input, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        User owner = userRepository.findById(actor.id())
                .orElseThrow(() -> new ResourceNotFoundException("User", actor.id()));

        Robot robot = robotRepository.findLockedById(input.getRobotId())
                .orElseThrow(RobotPairingException::new);
        if (!robot.getPairCode().equals(input.getPairCode())) {
            throw new RobotPairingException();
        }
        if (robot.getUser() != null && robot.getUser().getId() != actor.id()) {
            throw new ResourceInUseException("Robot is already paired with another account");
        }
        robot.setUser(owner);
        return mapper.toGet(robot);
    }

    @Transactional
    public ResGetRobotDTO unpair(@Positive long id, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        Robot robot = getLockedById(id);
        access.ownsRobot(actor, robot);
        robot.setUser(null);
        return mapper.toGet(robot);
    }

    public ResGetRobotDTO getById(@Positive long id, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        Robot robot = this.getById(id);
        access.ownsRobot(actor, robot);
        return mapper.toGet(robot);
    }

    public ResPageDTO<ResGetRobotDTO> getAll(@NotNull Pageable pageable, String query,
                                            Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        Page<Robot> page;
        if (query != null && !query.isBlank()) {
            access.requireAdmin(actor);
            page = searchByNameOrId(query.strip(), pageable);
        } else if (actor.isAdmin()) {
            page = this.getAll(pageable);
        } else {
            page = this.getByUserId(actor.id(), pageable);
        }
        return ResPageDTO.from(page.map(mapper::toGet));
    }

    @Transactional
    public ResUpdateRobotDTO update(@NotNull Robot input, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        Robot existing = getLockedById(input.getId());
        access.ownsRobot(actor, existing);

        String pairCode = input.getPairCode();
        User owner = input.getUser();
        User currentOwner = existing.getUser();
        boolean pairCodeChanged = pairCode != null && !pairCode.equals(existing.getPairCode());
        boolean ownerChanged = owner != null
                && (currentOwner == null || owner.getId() != currentOwner.getId());

        if (!actor.isAdmin() && (pairCodeChanged || ownerChanged)) {
            throw new AccessDeniedException("Only an administrator can change the pairing code or owner");
        }

        if (ownerChanged) {
            long userId = owner.getId();
            validation.requirePositiveId(userId, "User id");
            owner = userRepository.findById(userId)
                    .orElseThrow(() -> new ResourceNotFoundException("User", userId));
        }
        if (pairCodeChanged && robotRepository.existsByPairCodeAndIdNot(pairCode, existing.getId())) {
            throw new DuplicateResourceException("Pair code is already in use");
        }

        existing.setName(input.getName());
        if (pairCodeChanged) {
            existing.setPairCode(pairCode);
        }
        if (ownerChanged) {
            existing.setUser(owner);
        }
        validation.validate(existing);
        return mapper.toUpdate(robotRepository.save(existing));
    }

    @Transactional
    public void deleteById(@Positive long id, Authentication authentication) {
        var actor = access.getActorFromToken(authentication);
        Robot robot = getLockedById(id);
        access.ownsRobot(actor, robot);
        if (taskRepository.existsByRobotId(id) || alertRepository.existsByRobotId(id)
                || scheduleRepository.existsByRobotId(id)) {
            throw new ResourceInUseException("Cannot delete a robot that still has tasks, alerts or schedules");
        }
        robotRepository.delete(robot);
    }

    private Page<Robot> searchByNameOrId(String keyword, Pageable pageable) {
        long id;
        try {
            id = Long.parseLong(keyword);
        } catch (NumberFormatException ignored) {
            return robotRepository.findByNameContainingIgnoreCase(keyword, pageable);
        }
        return robotRepository.findByIdOrNameContainingIgnoreCase(id, keyword, pageable);
    }

    private Robot findRobot(long id) {
        validation.requirePositiveId(id, "Robot id");
        return robotRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Robot", id));
    }
}
