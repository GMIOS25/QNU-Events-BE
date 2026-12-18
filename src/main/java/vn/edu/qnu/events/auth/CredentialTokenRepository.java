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

public interface CredentialTokenRepository extends JpaRepository<CredentialToken, UUID> {

    @Query("SELECT t.userId FROM CredentialToken t WHERE t.tokenHash = :tokenHash")
    Optional<UUID> findUserIdByTokenHash(@Param("tokenHash") String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM CredentialToken t WHERE t.tokenHash = :tokenHash")
    Optional<CredentialToken> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    boolean existsByUserIdAndPurposeAndCreatedAtAfter(UUID userId, CredentialPurpose purpose, Instant createdAfter);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM CredentialToken t WHERE t.userId = :userId AND t.purpose = :purpose AND t.usedAt IS NULL")
    void deleteUnused(@Param("userId") UUID userId, @Param("purpose") CredentialPurpose purpose);
}
