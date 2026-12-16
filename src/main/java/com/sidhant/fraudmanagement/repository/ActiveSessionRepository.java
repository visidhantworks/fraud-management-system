package com.sidhant.fraudmanagement.repository;

import com.sidhant.fraudmanagement.entity.ActiveSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import com.sidhant.fraudmanagement.enums.UserRole;

public interface ActiveSessionRepository extends JpaRepository<ActiveSession, Long> {

    interface SessionIdentity {
        Long getId();
        String getEmail();
        UserRole getRole();
        LocalDateTime getLastActivityAt();
    }

    @Query("""
            select u.id as id, u.email as email, u.role as role, s.lastActivityAt as lastActivityAt
            from ActiveSession s join s.user u
            where s.sessionId = :sessionId and u.email = :email and s.active = true
            """)
    Optional<SessionIdentity> findActiveIdentity(@Param("sessionId") String sessionId,
                                                 @Param("email") String email);

    @Modifying
    @Transactional
    @Query("""
            update ActiveSession s set s.lastActivityAt = :now
            where s.user.id = :userId and s.sessionId = :sessionId and s.active = true
              and s.lastActivityAt > :idleCutoff and s.lastActivityAt <= :writeCutoff
            """)
    int touchIfDue(@Param("userId") Long userId, @Param("sessionId") String sessionId,
                   @Param("now") LocalDateTime now, @Param("idleCutoff") LocalDateTime idleCutoff,
                   @Param("writeCutoff") LocalDateTime writeCutoff);

    @Modifying
    @Transactional
    @Query(value = """
            insert into active_sessions (user_id, session_id, is_active, login_at, last_activity_at)
            values (:userId, :sessionId, true, :now, :now)
            on conflict (user_id) do update
                set session_id = excluded.session_id, is_active = true, login_at = excluded.login_at,
                    last_activity_at = excluded.last_activity_at, logout_at = null
                where not active_sessions.is_active
                   or active_sessions.last_activity_at is null or active_sessions.last_activity_at <= :idleCutoff
                   or active_sessions.login_at is null or active_sessions.login_at <= :tokenCutoff
            """, nativeQuery = true)
    int openSession(@Param("userId") Long userId, @Param("sessionId") String sessionId,
                    @Param("now") LocalDateTime now, @Param("idleCutoff") LocalDateTime idleCutoff,
                    @Param("tokenCutoff") LocalDateTime tokenCutoff);

    @Modifying
    @Transactional
    @Query("""
            update ActiveSession s set s.lastActivityAt =
                case when s.lastActivityAt < :now then :now else s.lastActivityAt end
            where s.user.id = :userId and s.sessionId = :sessionId
              and s.active = true and s.lastActivityAt > :cutoff
            """)
    int touchActiveSession(@Param("userId") Long userId, @Param("sessionId") String sessionId,
                           @Param("now") LocalDateTime now, @Param("cutoff") LocalDateTime cutoff);

    @Modifying
    @Transactional
    @Query("""
            update ActiveSession s set s.active = false, s.logoutAt = :now
            where s.user.id = :userId and s.sessionId = :sessionId and s.active = true
              and (s.lastActivityAt is null or s.lastActivityAt <= :cutoff)
            """)
    int expireIdleSession(@Param("userId") Long userId, @Param("sessionId") String sessionId,
                          @Param("now") LocalDateTime now, @Param("cutoff") LocalDateTime cutoff);

    @Modifying
    @Transactional
    @Query("""
            update ActiveSession s set s.active = false, s.logoutAt = :now
            where s.user.id = :userId and s.sessionId = :sessionId and s.active = true
            """)
    int logout(@Param("userId") Long userId, @Param("sessionId") String sessionId, @Param("now") LocalDateTime now);

    @Modifying
    @Transactional
    @Query("update ActiveSession s set s.active = false, s.logoutAt = :now where s.user.id = :userId and s.active = true")
    int closeSession(@Param("userId") Long userId, @Param("now") LocalDateTime now);
}
