package com.auramart.auth.repository;

import com.auramart.auth.domain.Role;
import com.auramart.auth.domain.User;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    @Query("SELECT count(u) > 0 FROM User u JOIN u.roles r WHERE r = :role")
    boolean existsWithRole(@Param("role") Role role);
}
