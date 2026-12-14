package com.algorecall.repository;

import com.algorecall.model.UserPreference;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserPreferenceRepository extends JpaRepository<UserPreference, Long> {
    Optional<UserPreference> findByUserId(Long userId);

    /** Usernames that have Google Calendar connected AND calendar sync switched on. */
    @Query("SELECT p.user.username FROM UserPreference p " +
           "WHERE p.calendarSync = true AND p.googleRefreshToken IS NOT NULL AND p.googleRefreshToken <> ''")
    List<String> findCalendarSyncUsernames();
}
