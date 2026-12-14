package com.algorecall.service;

import com.algorecall.dto.CalendarEventResponse;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.repository.RevisionScheduleRepository;
import com.algorecall.repository.UserPreferenceRepository;
import com.algorecall.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import com.algorecall.exception.BadRequestException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.RestClientResponseException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class GoogleCalendarService {

    private static final String CALENDAR_API_BASE = "https://www.googleapis.com/calendar/v3";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String CALENDAR_ID = "primary";
    private static final int DEFAULT_REVISION_DURATION_MIN = 15;
    private static final int DEFAULT_NEW_PROBLEM_DURATION_MIN = 25;
    private static final String CAL_SYNC_PATCH_MARKER = "CAL_SYNC_PATCH_V2";

    private final RevisionScheduleRepository revisionScheduleRepository;
    private final UserRepository userRepository;
    private final UserPreferenceRepository userPreferenceRepository;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;
    private final Clock clock;
    private final ZoneId appZoneId;
    private final TransactionTemplate transactionTemplate;

    @Value("${app.google.calendar.enabled:false}")
    private boolean calendarEnabled;

    @Value("${app.google.calendar.client-id:}")
    private String clientId;

    @Value("${app.google.calendar.client-secret:}")
    private String clientSecret;

    @Value("${app.google.calendar.redirect-uri:http://localhost:47822/api/calendar/oauth/callback}")
    private String oauthRedirectUri;

    // ─── System-browser OAuth flow ──────────────────────────────────

    static final String GOOGLE_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    static final String CALENDAR_EVENTS_SCOPE = "https://www.googleapis.com/auth/calendar.events";
    static final Duration OAUTH_STATE_TTL = Duration.ofMinutes(10);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private record PendingOAuth(String username, Instant expiresAt) {
    }

    /** The OAuth client used for a user: their own if they entered one, else the server's (from the environment). */
    record GoogleCredentials(String clientId, String clientSecret) {
        boolean usable() {
            return clientId != null && !clientId.isBlank() && clientSecret != null && !clientSecret.isBlank();
        }
    }

    static final String CLIENT_ID_SUFFIX = ".apps.googleusercontent.com";

    GoogleCredentials credentialsFor(UserPreference pref) {
        if (pref != null && pref.getGoogleClientId() != null && !pref.getGoogleClientId().isBlank()
                && pref.getGoogleClientSecret() != null && !pref.getGoogleClientSecret().isBlank()) {
            return new GoogleCredentials(pref.getGoogleClientId(), pref.getGoogleClientSecret());
        }
        return new GoogleCredentials(clientId, clientSecret);
    }

    private UserPreference preferenceOf(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        return userPreferenceRepository.findByUserId(user.getId()).orElse(null);
    }

    /** What the setup screen shows: whether sign-in can start, the user's client ID and a hint of the secret. */
    @Transactional(readOnly = true)
    public Map<String, Object> getCredentialsInfo(String username) {
        UserPreference pref = preferenceOf(username);
        boolean own = pref != null && pref.getGoogleClientId() != null && !pref.getGoogleClientId().isBlank();
        String secret = own ? pref.getGoogleClientSecret() : null;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("configured", credentialsFor(pref).usable());
        out.put("clientId", own ? pref.getGoogleClientId() : null);
        out.put("secretHint", secret == null || secret.length() < 4 ? null : "…" + secret.substring(secret.length() - 4));
        out.put("redirectUri", oauthRedirectUri);
        return out;
    }

    /**
     * Saves the user's own OAuth client. Changing it disconnects Google Calendar, since the stored
     * sign-in belongs to the previous client. A blank secret keeps the saved one (for editing the ID only).
     */
    @Transactional
    public Map<String, Object> saveCredentials(String username, String newClientId, String newClientSecret) {
        String id = newClientId == null ? "" : newClientId.strip();
        String secret = newClientSecret == null ? "" : newClientSecret.strip();
        if (!id.endsWith(CLIENT_ID_SUFFIX) || id.length() <= CLIENT_ID_SUFFIX.length() || id.contains(" ")) {
            throw new BadRequestException("That doesn't look like a Google OAuth client ID (it ends with " + CLIENT_ID_SUFFIX + ").");
        }
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        UserPreference pref = userPreferenceRepository.findByUserId(user.getId())
                .orElseGet(() -> UserPreference.builder().user(user).build());
        if (secret.isEmpty()) {
            if (pref.getGoogleClientSecret() == null || pref.getGoogleClientSecret().isBlank()) {
                throw new BadRequestException("Enter the client secret.");
            }
            secret = pref.getGoogleClientSecret();
        }
        if (secret.contains(" ") || secret.length() < 10) {
            throw new BadRequestException("That doesn't look like a Google OAuth client secret.");
        }
        boolean changed = !id.equals(pref.getGoogleClientId()) || !secret.equals(pref.getGoogleClientSecret());
        pref.setGoogleClientId(id);
        pref.setGoogleClientSecret(secret);
        if (changed && pref.getGoogleRefreshToken() != null) {
            pref.setGoogleRefreshToken(null);
            pref.setCalendarSync(false);
            revisionScheduleRepository.clearCalendarEventIds(user.getId());
        }
        userPreferenceRepository.save(pref);
        return getCredentialsInfo(username);
    }

    /** Removes the user's own OAuth client and disconnects Google Calendar. */
    @Transactional
    public Map<String, Object> clearCredentials(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        userPreferenceRepository.findByUserId(user.getId()).ifPresent(pref -> {
            pref.setGoogleClientId(null);
            pref.setGoogleClientSecret(null);
            pref.setGoogleRefreshToken(null);
            pref.setCalendarSync(false);
            userPreferenceRepository.save(pref);
            revisionScheduleRepository.clearCalendarEventIds(user.getId());
        });
        return getCredentialsInfo(username);
    }

    /** One-time OAuth state tokens → username, valid for {@link #OAUTH_STATE_TTL}. */
    private final Map<String, PendingOAuth> pendingOAuthStates = new ConcurrentHashMap<>();

    /** The redirect URI used by the system-browser flow (must match in the auth URL and the code exchange). */
    public String getOAuthRedirectUri() {
        return oauthRedirectUri;
    }

    /**
     * Builds the Google consent URL for the system-browser flow and remembers a one-time state token
     * for {@code username}.
     */
    public String buildOAuthStartUrl(String username) {
        GoogleCredentials creds = credentialsFor(preferenceOf(username));
        if (!creds.usable()) {
            throw new BadRequestException("Add your Google OAuth client ID and secret first.");
        }
        purgeExpiredOAuthStates();
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        pendingOAuthStates.put(state, new PendingOAuth(username, clock.instant().plus(OAUTH_STATE_TTL)));

        Map<String, String> params = new LinkedHashMap<>();
        params.put("client_id", creds.clientId());
        params.put("redirect_uri", oauthRedirectUri);
        params.put("response_type", "code");
        params.put("scope", CALENDAR_EVENTS_SCOPE);
        params.put("access_type", "offline");
        params.put("prompt", "consent");
        params.put("include_granted_scopes", "true");
        params.put("state", state);
        return GOOGLE_AUTH_URL + "?" + params.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    /**
     * Validates and consumes a state token. Returns the username it was issued for, or null when the
     * token is unknown, already used or expired.
     */
    public String consumeOAuthState(String state) {
        purgeExpiredOAuthStates();
        if (state == null || state.isBlank()) return null;
        PendingOAuth pending = pendingOAuthStates.remove(state);
        if (pending == null || !pending.expiresAt().isAfter(clock.instant())) return null;
        return pending.username();
    }

    private void purgeExpiredOAuthStates() {
        Instant now = clock.instant();
        pendingOAuthStates.values().removeIf(p -> !p.expiresAt().isAfter(now));
    }

    /** Connection status for polling: {connected, calendarSync}. */
    @Transactional(readOnly = true)
    public Map<String, Boolean> getStatus(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        UserPreference pref = userPreferenceRepository.findByUserId(user.getId()).orElse(null);
        boolean connected = pref != null && pref.getGoogleRefreshToken() != null && !pref.getGoogleRefreshToken().isBlank();
        boolean sync = pref != null && Boolean.TRUE.equals(pref.getCalendarSync());
        Map<String, Boolean> out = new LinkedHashMap<>();
        out.put("connected", connected);
        out.put("calendarSync", sync);
        return out;
    }

    // ─── OAuth token exchange ───────────────────────────────────────

    /**
     * Exchanges a one-time authorization code for access + refresh tokens.
     * Stores the refresh token in UserPreference for future use.
     */
    @Transactional
    public void exchangeAuthCode(String username, String authCode, String redirectUri) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        GoogleCredentials creds = credentialsFor(userPreferenceRepository.findByUserId(user.getId()).orElse(null));
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        params.add("code", authCode);
        params.add("client_id", creds.clientId());
        params.add("client_secret", creds.clientSecret());
        params.add("redirect_uri", redirectUri);
        params.add("grant_type", "authorization_code");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(params, headers);

        try {
            ResponseEntity<String> response = restTemplate.exchange(TOKEN_URL, HttpMethod.POST, request, String.class);
            JsonNode body = objectMapper.readTree(response.getBody());

            String refreshToken = body.has("refresh_token") ? body.get("refresh_token").asText() : null;
            if (refreshToken == null || refreshToken.isBlank()) {
                throw new BadRequestException("No refresh token received. Make sure access_type=offline and prompt=consent are set.");
            }

            UserPreference pref = userPreferenceRepository.findByUserId(user.getId())
                    .orElseGet(() -> UserPreference.builder().user(user).build());
            pref.setGoogleRefreshToken(refreshToken);
            pref.setCalendarSync(true);
            userPreferenceRepository.save(pref);

            log.info("Google Calendar connected for user {}", username);
        } catch (BadRequestException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to exchange auth code for user {}: {}", username, e.getMessage());
            throw new BadRequestException("Failed to connect Google Calendar. Please try again.");
        }
    }

    /**
     * Disconnects Google Calendar by clearing the stored refresh token. Events already in the user's
     * calendar are left alone, but the revisions forget their event ids so a later reconnect re-syncs
     * cleanly (instead of trying to update events of a possibly different Google account).
     */
    @Transactional
    public void disconnect(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        UserPreference pref = userPreferenceRepository.findByUserId(user.getId()).orElse(null);
        if (pref != null) {
            pref.setGoogleRefreshToken(null);
            pref.setCalendarSync(false);
            userPreferenceRepository.save(pref);
        }
        revisionScheduleRepository.clearCalendarEventIds(user.getId());
        log.info("Google Calendar disconnected for user {}", username);
    }

    /**
     * Refresh token revoked/expired: disconnect (so we stop retrying) and forget the event ids.
     * Must run inside a transaction.
     */
    private void disconnectAfterInvalidGrant(UserPreference pref, Long userId, String username) {
        pref.setGoogleRefreshToken(null);
        pref.setCalendarSync(false);
        userPreferenceRepository.save(pref);
        revisionScheduleRepository.clearCalendarEventIds(userId);
        log.warn("Google refresh token for user {} is no longer valid (invalid_grant); calendar sync disabled", username);
    }

    /**
     * Gets a fresh access token using the stored refresh token.
     */
    private String getAccessToken(String refreshToken, GoogleCredentials creds) {
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        params.add("refresh_token", refreshToken);
        params.add("client_id", creds.clientId());
        params.add("client_secret", creds.clientSecret());
        params.add("grant_type", "refresh_token");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(params, headers);

        ResponseEntity<String> response = restTemplate.exchange(TOKEN_URL, HttpMethod.POST, request, String.class);
        try {
            JsonNode body = objectMapper.readTree(response.getBody());
            return body.get("access_token").asText();
        } catch (Exception e) {
            throw new RuntimeException("Failed to refresh access token: " + e.getMessage());
        }
    }

    // ─── Calendar sync ──────────────────────────────────────────────

    /**
     * Syncs all unsynced PENDING revisions for a user using stored refresh token.
     * Runs asynchronously so it doesn't block the API response.
     */
    @Async
    public void syncUnsyncedRevisions(String username) {
        if (!calendarEnabled) return;
        syncUserInOwnTransaction(username);
    }

    /** One user's sync in its own (short) transaction. */
    private void syncUserInOwnTransaction(String username) {
        transactionTemplate.executeWithoutResult(status -> doSyncUnsyncedRevisions(username));
    }

    private void doSyncUnsyncedRevisions(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        UserPreference pref = userPreferenceRepository.findByUserId(user.getId()).orElse(null);
        if (pref == null || pref.getGoogleRefreshToken() == null || pref.getGoogleRefreshToken().isBlank()) {
            return;
        }
        // Respect the user's "calendar sync" toggle
        if (!Boolean.TRUE.equals(pref.getCalendarSync())) {
            return;
        }

        int revDuration = resolveDuration(pref.getRevisionDuration(), DEFAULT_REVISION_DURATION_MIN,
                "revisionDuration", username);
        int newDuration = resolveDuration(pref.getNewProblemDuration(), DEFAULT_NEW_PROBLEM_DURATION_MIN,
                "newProblemDuration", username);

        // Get ALL revisions for this user (need full picture to avoid duplicates)
        List<RevisionSchedule> allRevisions = revisionScheduleRepository.findByUserId(user.getId());

        List<RevisionSchedule> unsynced = allRevisions.stream()
                .filter(rs -> rs.getStatus() == RevisionSchedule.Status.PENDING)
                .filter(rs -> rs.getCalendarEventId() == null)
                .filter(rs -> !rs.getScheduledDate().isBefore(LocalDate.now(clock)))
                .toList();

        if (unsynced.isEmpty()) return;

        String accessToken;
        try {
            accessToken = getAccessToken(pref.getGoogleRefreshToken(), credentialsFor(pref));
        } catch (RestClientResponseException e) {
            if (isInvalidGrant(e)) {
                // Refresh token revoked/expired: disconnect so we stop retrying every few minutes
                disconnectAfterInvalidGrant(pref, user.getId(), username);
            } else {
                log.error("Failed to get access token for user {}: status={}", username, e.getStatusCode().value());
            }
            return;
        } catch (Exception e) {
            log.error("Failed to get access token for user {}: {}", username, e.getMessage());
            return;
        }

        // Group unsynced by (scheduledDate, studyPlanId)
        Map<String, List<RevisionSchedule>> unsyncedGrouped = unsynced.stream()
                .collect(Collectors.groupingBy(rs ->
                        rs.getScheduledDate() + "|" + rs.getStudyPlanProblem().getStudyPlan().getId()));

        int synced = 0;
        for (var entry : unsyncedGrouped.entrySet()) {
            List<RevisionSchedule> unsyncedGroup = entry.getValue();
            LocalDate date = unsyncedGroup.get(0).getScheduledDate();
            Long planId = unsyncedGroup.get(0).getStudyPlanProblem().getStudyPlan().getId();

            // Find ALL revisions for this (date, plan) — including already-synced ones
            List<RevisionSchedule> fullGroup = allRevisions.stream()
                    .filter(rs -> rs.getScheduledDate().equals(date))
                    .filter(rs -> rs.getStudyPlanProblem().getStudyPlan().getId().equals(planId))
                    .filter(rs -> rs.getStatus() == RevisionSchedule.Status.PENDING)
                    .toList();

            // Deduplicate: keep only distinct problems (take the one with the highest revision number)
            Map<Long, RevisionSchedule> uniqueProblems = new LinkedHashMap<>();
            for (RevisionSchedule rs : fullGroup) {
                Long problemId = rs.getProblem().getId();
                RevisionSchedule existing = uniqueProblems.get(problemId);
                if (existing == null || rs.getRevisionNumber() > existing.getRevisionNumber()) {
                    uniqueProblems.put(problemId, rs);
                }
            }
            List<RevisionSchedule> deduped = new ArrayList<>(uniqueProblems.values());

            // Check if any sibling already has an eventId
            String existingEventId = fullGroup.stream()
                    .map(RevisionSchedule::getCalendarEventId)
                    .filter(id -> id != null && !id.isBlank())
                    .findFirst()
                    .orElse(null);

            try {
                String traceId = UUID.randomUUID().toString().substring(0, 8);
                String eventId;
                if (existingEventId != null) {
                    eventId = updatePlanDayCalendarEvent(existingEventId, deduped, accessToken, revDuration, newDuration);
                } else {
                    eventId = createPlanDayCalendarEvent(deduped, accessToken, revDuration, newDuration);
                }

                for (RevisionSchedule rs : unsyncedGroup) {
                    rs.setCalendarEventId(eventId);
                    revisionScheduleRepository.save(rs);
                    synced++;
                }
                log.info("{} synced plan={} date={} revisions={} traceId={}",
                        CAL_SYNC_PATCH_MARKER, planId, date, unsyncedGroup.size(), traceId);
            } catch (Exception e) {
                log.error("Failed to sync calendar event for plan {} on {}: {}",
                        planId, date, e.getMessage());
            }
        }

        if (synced > 0) {
            log.info("Synced {} revisions to Google Calendar for user {}", synced, username);
        }
    }

    /**
     * Syncs all unsynced revisions for ALL users that have calendar connected and sync enabled.
     * Called by the scheduler (every 5 minutes). Deliberately NOT transactional: each user's
     * sync runs in its own transaction so no sweep-wide transaction is held across HTTP calls.
     */
    public void syncAllUsers() {
        if (!calendarEnabled) return;

        List<String> usernames = userPreferenceRepository.findCalendarSyncUsernames();

        for (String username : usernames) {
            try {
                syncUserInOwnTransaction(username);
            } catch (Exception e) {
                log.error("Calendar sync failed for user {}: {}", username, e.getMessage());
            }
        }
    }

    private boolean isInvalidGrant(RestClientResponseException e) {
        String body = e.getResponseBodyAsString();
        return body != null && body.contains("invalid_grant");
    }

    // ─── Event cleanup after revisions are deleted / moved ──────────

    /** What to do with the affected events, read in one short transaction. */
    private record ReconcileWork(Long userId, String refreshToken, GoogleCredentials credentials, int revDuration, int newDuration,
                                 Map<String, List<RevisionSchedule>> remainingByEventId) {
    }

    /**
     * Called (via {@link CalendarSyncCoordinator}) after a transaction that deleted, moved or renumbered
     * revisions has committed. For every affected plan-day event: if no revision references it anymore
     * the Google event is deleted, otherwise it is rebuilt from the remaining revisions. Then unsynced
     * revisions are pushed as usual. Does nothing unless calendar sync is connected and enabled; errors
     * are logged, never thrown.
     */
    @Async
    public void reconcileEventsAndSync(String username, Set<String> affectedEventIds) {
        if (!calendarEnabled) return;
        if (affectedEventIds != null && !affectedEventIds.isEmpty()) {
            try {
                reconcileEvents(username, affectedEventIds);
            } catch (Exception e) {
                log.error("Calendar event cleanup failed for user {}: {}", username, e.getMessage());
            }
        }
        try {
            syncUserInOwnTransaction(username);
        } catch (Exception e) {
            log.error("Calendar sync failed for user {}: {}", username, e.getMessage());
        }
    }

    /** DB reads/writes in short transactions; the Google calls run outside any transaction. */
    void reconcileEvents(String username, Set<String> affectedEventIds) {
        ReconcileWork work = transactionTemplate.execute(status -> loadReconcileWork(username, affectedEventIds));
        if (work == null || work.remainingByEventId().isEmpty()) return;

        String accessToken;
        try {
            accessToken = getAccessToken(work.refreshToken(), work.credentials());
        } catch (RestClientResponseException e) {
            if (isInvalidGrant(e)) {
                transactionTemplate.executeWithoutResult(status ->
                        userPreferenceRepository.findByUserId(work.userId())
                                .ifPresent(pref -> disconnectAfterInvalidGrant(pref, work.userId(), username)));
            } else {
                log.error("Failed to get access token for user {}: status={}", username, e.getStatusCode().value());
            }
            return;
        } catch (Exception e) {
            log.error("Failed to get access token for user {}: {}", username, e.getMessage());
            return;
        }

        Map<String, String> recreated = new LinkedHashMap<>();
        int deleted = 0;
        int updated = 0;
        for (var entry : work.remainingByEventId().entrySet()) {
            String eventId = entry.getKey();
            List<RevisionSchedule> remaining = entry.getValue();
            try {
                if (remaining.isEmpty()) {
                    deleteCalendarEvent(eventId, accessToken);
                    deleted++;
                } else {
                    String newId = updatePlanDayCalendarEvent(eventId, remaining, accessToken,
                            work.revDuration(), work.newDuration());
                    if (newId != null && !newId.equals(eventId)) recreated.put(eventId, newId);
                    updated++;
                }
            } catch (Exception e) {
                log.error("Failed to clean up calendar event {} for user {}: {}", eventId, username, e.getMessage());
            }
        }

        if (!recreated.isEmpty()) {
            transactionTemplate.executeWithoutResult(status -> recreated.forEach((oldId, newId) ->
                    revisionScheduleRepository.replaceCalendarEventId(work.userId(), oldId, newId)));
        }
        log.info("Calendar cleanup for user {}: {} event(s) deleted, {} rebuilt", username, deleted, updated);
    }

    private ReconcileWork loadReconcileWork(String username, Set<String> eventIds) {
        User user = userRepository.findByUsername(username).orElse(null);
        if (user == null) return null;
        UserPreference pref = userPreferenceRepository.findByUserId(user.getId()).orElse(null);
        if (pref == null || pref.getGoogleRefreshToken() == null || pref.getGoogleRefreshToken().isBlank()
                || !Boolean.TRUE.equals(pref.getCalendarSync())) {
            return null;
        }
        int revDuration = resolveDuration(pref.getRevisionDuration(), DEFAULT_REVISION_DURATION_MIN,
                "revisionDuration", username);
        int newDuration = resolveDuration(pref.getNewProblemDuration(), DEFAULT_NEW_PROBLEM_DURATION_MIN,
                "newProblemDuration", username);

        Map<String, List<RevisionSchedule>> remainingByEventId = new LinkedHashMap<>();
        for (String eventId : eventIds) {
            if (eventId == null || eventId.isBlank()) continue;
            List<RevisionSchedule> remaining =
                    revisionScheduleRepository.findByUserIdAndCalendarEventIdFetched(user.getId(), eventId);
            remainingByEventId.put(eventId, dedupeByProblem(remaining));
        }
        return new ReconcileWork(user.getId(), pref.getGoogleRefreshToken(), credentialsFor(pref), revDuration, newDuration,
                remainingByEventId);
    }

    /** One entry per problem (the highest revision number wins), in the given order. */
    private static List<RevisionSchedule> dedupeByProblem(List<RevisionSchedule> revisions) {
        Map<Long, RevisionSchedule> uniqueProblems = new LinkedHashMap<>();
        if (revisions != null) {
            for (RevisionSchedule rs : revisions) {
                Long problemId = rs.getProblem().getId();
                RevisionSchedule existing = uniqueProblems.get(problemId);
                if (existing == null || rs.getRevisionNumber() > existing.getRevisionNumber()) {
                    uniqueProblems.put(problemId, rs);
                }
            }
        }
        return new ArrayList<>(uniqueProblems.values());
    }

    /** Deletes a Google Calendar event; 404/410 mean it is already gone. */
    private void deleteCalendarEvent(String eventId, String accessToken) {
        String url = CALENDAR_API_BASE + "/calendars/" + CALENDAR_ID + "/events/" + eventId;
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        try {
            restTemplate.exchange(url, HttpMethod.DELETE, new HttpEntity<>(headers), String.class);
            log.info("Deleted calendar event {}", eventId);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 404 || status == 410) {
                log.info("Calendar event {} already gone (status={})", eventId, status);
                return;
            }
            throw new RuntimeException("Failed to delete Google Calendar event " + eventId + ": status=" + status);
        }
    }

    /**
     * Original sync method for backward compatibility (manual sync with provided token).
     */
    @Transactional
    public List<CalendarEventResponse> syncRevisions(String username, String accessToken) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        UserPreference pref = userPreferenceRepository.findByUserId(user.getId())
                .orElseGet(() -> UserPreference.builder().user(user).build());
        int revDuration = resolveDuration(pref.getRevisionDuration(), DEFAULT_REVISION_DURATION_MIN,
                "revisionDuration", username);
        int newDuration = resolveDuration(pref.getNewProblemDuration(), DEFAULT_NEW_PROBLEM_DURATION_MIN,
                "newProblemDuration", username);

        List<RevisionSchedule> allRevisions = revisionScheduleRepository.findByUserId(user.getId());
        List<RevisionSchedule> unsynced = allRevisions.stream()
                .filter(rs -> rs.getStatus() == RevisionSchedule.Status.PENDING)
                .filter(rs -> rs.getCalendarEventId() == null)
                .filter(rs -> !rs.getScheduledDate().isBefore(LocalDate.now(clock)))
                .toList();

        Map<String, List<RevisionSchedule>> unsyncedGrouped = unsynced.stream()
                .collect(Collectors.groupingBy(rs ->
                        rs.getScheduledDate() + "|" + rs.getStudyPlanProblem().getStudyPlan().getId()));

        List<CalendarEventResponse> responses = new ArrayList<>();
        for (var entry : unsyncedGrouped.entrySet()) {
            List<RevisionSchedule> unsyncedGroup = entry.getValue();
            LocalDate date = unsyncedGroup.get(0).getScheduledDate();
            Long planId = unsyncedGroup.get(0).getStudyPlanProblem().getStudyPlan().getId();

            List<RevisionSchedule> fullGroup = allRevisions.stream()
                    .filter(rs -> rs.getScheduledDate().equals(date))
                    .filter(rs -> rs.getStudyPlanProblem().getStudyPlan().getId().equals(planId))
                    .filter(rs -> rs.getStatus() == RevisionSchedule.Status.PENDING)
                    .toList();

            Map<Long, RevisionSchedule> uniqueProblems = new LinkedHashMap<>();
            for (RevisionSchedule rs : fullGroup) {
                Long problemId = rs.getProblem().getId();
                RevisionSchedule existing = uniqueProblems.get(problemId);
                if (existing == null || rs.getRevisionNumber() > existing.getRevisionNumber()) {
                    uniqueProblems.put(problemId, rs);
                }
            }
            List<RevisionSchedule> deduped = new ArrayList<>(uniqueProblems.values());

            String existingEventId = fullGroup.stream()
                    .map(RevisionSchedule::getCalendarEventId)
                    .filter(id -> id != null && !id.isBlank())
                    .findFirst().orElse(null);

            try {
                String eventId;
                if (existingEventId != null) {
                    eventId = updatePlanDayCalendarEvent(existingEventId, deduped, accessToken, revDuration, newDuration);
                } else {
                    eventId = createPlanDayCalendarEvent(deduped, accessToken, revDuration, newDuration);
                }
                for (RevisionSchedule rs : unsyncedGroup) {
                    rs.setCalendarEventId(eventId);
                    revisionScheduleRepository.save(rs);
                }
                responses.add(CalendarEventResponse.builder()
                        .revisionId(unsyncedGroup.get(0).getId())
                        .problemTitle(unsyncedGroup.get(0).getStudyPlanProblem().getStudyPlan().getName()
                                + " (" + deduped.size() + " problems)")
                        .scheduledDate(date)
                        .calendarEventId(eventId)
                        .calendarLink("https://calendar.google.com/calendar/event?eid=" + eventId)
                        .build());
            } catch (Exception e) {
                log.error("Failed to create calendar event for plan group: {}", e.getMessage());
            }
        }

        log.info("Synced {} plan events to Google Calendar for user {}", responses.size(), username);
        return responses;
    }

    @Transactional(readOnly = true)
    public List<CalendarEventResponse> getUserCalendarEvents(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        return revisionScheduleRepository.findByUserId(user.getId()).stream()
                .filter(rs -> rs.getCalendarEventId() != null)
                .map(rs -> CalendarEventResponse.builder()
                        .revisionId(rs.getId())
                        .problemTitle(rs.getProblem().getTitle())
                        .scheduledDate(rs.getScheduledDate())
                        .calendarEventId(rs.getCalendarEventId())
                        .calendarLink("https://calendar.google.com/calendar/event?eid=" + rs.getCalendarEventId())
                        .build())
                .collect(Collectors.toList());
    }

    // ─── Calendar event helpers ─────────────────────────────────────

    private Map<String, Object> buildEventPayload(List<RevisionSchedule> group,
                                                   int revDuration, int newDuration) {
        if (group == null || group.isEmpty()) {
            throw new IllegalArgumentException("Cannot build calendar event payload from an empty group");
        }

        RevisionSchedule first = group.get(0);
        LocalDate date = first.getScheduledDate();
        String planName = first.getStudyPlanProblem().getStudyPlan().getName();
        // Use the plan's reminderTime (default 9:00 AM)
        LocalTime startTime = LocalTime.of(9, 0);
        if (first.getStudyPlanProblem().getStudyPlan().getReminderTime() != null) {
            startTime = first.getStudyPlanProblem().getStudyPlan().getReminderTime();
        }
        // Calculate total duration per problem
        int safeRevDuration = Math.max(1, revDuration);
        int safeNewDuration = Math.max(1, newDuration);
        int totalMinutes = 0;
        for (RevisionSchedule rs : group) {
            totalMinutes += (rs.getRevisionNumber() == 1) ? safeNewDuration : safeRevDuration;
        }
        int safeTotalMinutes = Math.max(1, totalMinutes);
        LocalDateTime startDateTimeObj = date.atTime(startTime);
        LocalDateTime endDateTimeObj = startDateTimeObj.plusMinutes(safeTotalMinutes);
        
        ZoneId zone = appZoneId;
        String startDateTime = startDateTimeObj.atZone(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        String endDateTime = endDateTimeObj.atZone(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);

        // Build HTML description with proper formatting
        StringBuilder desc = new StringBuilder();
        desc.append("<b>📚 ").append(planName).append("</b><br>");
        desc.append("<i>").append(group.size()).append(" problem(s) · ")
                .append(totalMinutes).append(" min total</i><br><br>");

        for (int i = 0; i < group.size(); i++) {
            RevisionSchedule rs = group.get(i);
            int dur = (rs.getRevisionNumber() == 1) ? safeNewDuration : safeRevDuration;
            String title = rs.getProblem().getTitle();
            String problemUrl = rs.getProblem().getUrl();
            String platform = rs.getProblem().getPlatform() != null ? rs.getProblem().getPlatform() : "";

            desc.append("<b>").append(i + 1).append(". ");
            if (problemUrl != null && !problemUrl.isBlank()) {
                desc.append("<a href=\"").append(problemUrl).append("\">").append(title).append("</a>");
            } else {
                desc.append(title);
            }
            desc.append("</b><br>");
            desc.append("   Rev #").append(rs.getRevisionNumber())
                    .append(" · ").append(dur).append(" min");
            if (!platform.isBlank()) {
                desc.append(" · ").append(platform);
            }
            desc.append("<br>");
            if (i < group.size() - 1) {
                desc.append("<br>");
            }
        }

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("summary", "AlgoRecall: " + planName + " – " + group.size() + " problem(s)");
        event.put("description", desc.toString());

        Map<String, String> start = new LinkedHashMap<>();
        start.put("dateTime", startDateTime);
        // Google expects an IANA zone name; a bare offset zone is already encoded in dateTime.
        if (!(zone instanceof ZoneOffset)) start.put("timeZone", zone.getId());
        event.put("start", start);

        Map<String, String> end = new LinkedHashMap<>();
        end.put("dateTime", endDateTime);
        if (!(zone instanceof ZoneOffset)) end.put("timeZone", zone.getId());
        event.put("end", end);

        Map<String, Object> reminders = new LinkedHashMap<>();
        reminders.put("useDefault", false);
        List<Map<String, Object>> overrides = new ArrayList<>();
        Map<String, Object> popup = new LinkedHashMap<>();
        popup.put("method", "popup");
        popup.put("minutes", 30);
        overrides.add(popup);
        // Google sends this email itself, so reminders arrive even when the user's Mac is off.
        Map<String, Object> email = new LinkedHashMap<>();
        email.put("method", "email");
        email.put("minutes", 30);
        overrides.add(email);
        reminders.put("overrides", overrides);
        event.put("reminders", reminders);

        return event;
    }

    private String createPlanDayCalendarEvent(List<RevisionSchedule> group, String accessToken,
                                              int revDuration, int newDuration) {
        String url = CALENDAR_API_BASE + "/calendars/" + CALENDAR_ID + "/events";
        String traceId = UUID.randomUUID().toString().substring(0, 8);

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> event = buildEventPayload(group, revDuration, newDuration);
        validateEventPayload(event, traceId);

        try {
            String body = objectMapper.writeValueAsString(event);
            HttpEntity<String> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.POST, request, String.class);

            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                JsonNode responseNode = objectMapper.readTree(response.getBody());
                return responseNode.get("id").asText();
            }
        } catch (RestClientResponseException e) {
            log.error("{} traceId={} Google Calendar CREATE error status={} start={} end={} responseBody={}",
                    CAL_SYNC_PATCH_MARKER,
                    traceId,
                    e.getStatusCode().value(),
                    extractDateTime(event, "start"),
                    extractDateTime(event, "end"),
                    e.getResponseBodyAsString());
            throw new RuntimeException("Failed to create Google Calendar event: " + e.getMessage());
        } catch (Exception e) {
            log.error("{} traceId={} Google Calendar CREATE error: {}", CAL_SYNC_PATCH_MARKER, traceId, e.getMessage());
            throw new RuntimeException("Failed to create Google Calendar event: " + e.getMessage());
        }

        throw new RuntimeException("Failed to create Google Calendar event: empty response");
    }

    private int resolveDuration(Integer configuredValue, int fallbackValue, String settingName, String username) {
        if (configuredValue == null) {
            return fallbackValue;
        }
        if (configuredValue <= 0) {
            log.warn("Invalid {}={} for user {}. Falling back to {} minutes.",
                    settingName, configuredValue, username, fallbackValue);
            return fallbackValue;
        }
        return configuredValue;
    }

    private String updatePlanDayCalendarEvent(String eventId, List<RevisionSchedule> group,
                                              String accessToken, int revDuration, int newDuration) {
        String url = CALENDAR_API_BASE + "/calendars/" + CALENDAR_ID + "/events/" + eventId;
        String traceId = UUID.randomUUID().toString().substring(0, 8);

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        headers.setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> event = buildEventPayload(group, revDuration, newDuration);
        validateEventPayload(event, traceId);

        try {
            String body = objectMapper.writeValueAsString(event);
            HttpEntity<String> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.PUT, request, String.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                log.info("Updated calendar event {} with {} problems", eventId, group.size());
                return eventId;
            }
        } catch (RestClientResponseException e) {
            log.warn("{} traceId={} Failed to update event {}, creating new one: status={} start={} end={} responseBody={}",
                    CAL_SYNC_PATCH_MARKER,
                    traceId,
                    eventId,
                    e.getStatusCode().value(),
                    extractDateTime(event, "start"),
                    extractDateTime(event, "end"),
                    e.getResponseBodyAsString());
            return createPlanDayCalendarEvent(group, accessToken, revDuration, newDuration);
        } catch (Exception e) {
            log.warn("{} traceId={} Failed to update event {}, creating new one: {}",
                    CAL_SYNC_PATCH_MARKER, traceId, eventId, e.getMessage());
            // Fall back to creating a new event if update fails
            return createPlanDayCalendarEvent(group, accessToken, revDuration, newDuration);
        }

        return eventId;
    }

    private void validateEventPayload(Map<String, Object> event, String traceId) {
        String startStr = extractDateTime(event, "start");
        String endStr = extractDateTime(event, "end");
        if (startStr == null || endStr == null) {
            throw new IllegalStateException("Missing start/end dateTime in calendar payload");
        }

        OffsetDateTime start = OffsetDateTime.parse(startStr);
        OffsetDateTime end = OffsetDateTime.parse(endStr);
        if (!end.isAfter(start)) {
            throw new IllegalStateException("Invalid payload range, end must be after start");
        }

        log.info("{} traceId={} payload-window start={} end={}", CAL_SYNC_PATCH_MARKER, traceId, startStr, endStr);
    }

    @SuppressWarnings("unchecked")
    private String extractDateTime(Map<String, Object> event, String key) {
        Object node = event.get(key);
        if (!(node instanceof Map<?, ?> mapNode)) {
            return null;
        }
        Object dateTime = ((Map<String, Object>) mapNode).get("dateTime");
        return dateTime != null ? dateTime.toString() : null;
    }
}
