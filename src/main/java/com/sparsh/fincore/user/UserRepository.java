package com.sparsh.fincore.user;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    /** Friendly duplicate check before insert; the unique index is still the real guard. */
    boolean existsByEmail(String email);

    /**
     * Just the status, straight from the database. A query that returns a column, not an entity, so it can never be
     * answered from a copy cached earlier in the same transaction. Used by MovementExecutor (decision 0033).
     */
    @Query("select u.status from User u where u.id = :id")
    Optional<UserStatus> findStatusById(@Param("id") Long id);
}
