package vn.edu.qnu.events.auth;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {
    Optional<AppUser> findByLoginId(String loginId);
    Optional<AppUser> findByStudentCode(String studentCode);
    Optional<AppUser> findByGoogleSub(String googleSub);
    boolean existsByLoginId(String loginId);

    @Query("SELECT u FROM AppUser u WHERE LOWER(u.email) = LOWER(:email)")
    Optional<AppUser> findByEmailIgnoreCase(@Param("email") String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM AppUser u WHERE u.loginId = :loginId")
    Optional<AppUser> findByLoginIdForUpdate(@Param("loginId") String loginId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM AppUser u WHERE u.googleSub = :googleSub")
    Optional<AppUser> findByGoogleSubForUpdate(@Param("googleSub") String googleSub);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM AppUser u WHERE LOWER(u.email) = LOWER(:email)")
    Optional<AppUser> findByEmailIgnoreCaseForUpdate(@Param("email") String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM AppUser u WHERE u.id = :id")
    Optional<AppUser> findByIdForUpdate(@Param("id") UUID id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE AppUser u
               SET u.googleSub = :googleSub,
                   u.updatedAt = :updatedAt
             WHERE u.id = :id
               AND u.googleSub IS NULL
            """)
    int bindGoogleSubIfUnbound(@Param("id") UUID id, @Param("googleSub") String googleSub, @Param("updatedAt") Instant updatedAt);
}

