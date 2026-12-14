package com.algorecall.profiles;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every 10 minutes (first run 1 minute after start-up): auto-completes revisions for linked profiles. */
@Component
@RequiredArgsConstructor
@Slf4j
public class ProfileSyncScheduler {

    private final ProfileSyncService profileSyncService;

    @Value("${app.profiles.auto-sync:false}")
    private boolean enabled;

    @Scheduled(fixedDelayString = "${app.profiles.sync-delay-ms:600000}",
               initialDelayString = "${app.profiles.sync-initial-delay-ms:60000}")
    public void syncLinkedProfiles() {
        if (!enabled) return;
        try {
            profileSyncService.syncAllLinkedUsers();
        } catch (Exception e) {
            log.error("Profile sync job failed: {}", e.getMessage(), e);
        }
    }
}
