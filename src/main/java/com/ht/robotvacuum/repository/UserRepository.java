package com.ht.robotvacuum.repository;

import com.ht.robotvacuum.model.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUsername(String username);

    boolean existsByUsername(String username);

    boolean existsByUsernameAndIdNot(String username, long id);

    Page<User> findByNameContainingIgnoreCase(String name, Pageable pageable);

    Page<User> findByIdOrNameContainingIgnoreCase(long id, String name, Pageable pageable);

    @Query("select u.id from User u where u.refreshToken = :hash")
    Optional<Long> findIdByRefreshToken(@Param("hash") String hash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findLockedById(@Param("id") long id);
}
