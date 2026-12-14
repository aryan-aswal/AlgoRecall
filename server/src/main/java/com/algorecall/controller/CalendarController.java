package com.algorecall.controller;

import com.algorecall.dto.*;
import com.algorecall.service.GoogleCalendarService;
import com.algorecall.service.RevisionService;
import jakarta.validation.Valid;
import com.algorecall.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/calendar")
@RequiredArgsConstructor
@Slf4j
public class CalendarController {

    private final GoogleCalendarService googleCalendarService;
    private final RevisionService revisionService;

    @PostMapping("/authorize")
    public ResponseEntity<Map<String, String>> authorizeCalendar(
            @RequestBody Map<String, String> body,
            @AuthenticationPrincipal UserDetails userDetails) {
        String code = body.get("code");
        String redirectUri = body.getOrDefault("redirectUri", "postmessage");
        if (code == null || code.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Authorization code is required"));
        }
        googleCalendarService.exchangeAuthCode(userDetails.getUsername(), code, redirectUri);
        // Auto-sync existing unsynced revisions (async, fire-and-forget)
        googleCalendarService.syncUnsyncedRevisions(userDetails.getUsername());
        return ResponseEntity.ok(Map.of("message", "Google Calendar connected"));
    }

    // ─── The user's own Google OAuth client ─────────────────────────

    /** {configured, clientId, secretHint, redirectUri}. The secret itself is never returned. */
    @GetMapping("/credentials")
    public ResponseEntity<Map<String, Object>> credentials(@AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(googleCalendarService.getCredentialsInfo(userDetails.getUsername()));
    }

    @PutMapping("/credentials")
    public ResponseEntity<Map<String, Object>> saveCredentials(@RequestBody Map<String, String> body,
                                                               @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(googleCalendarService.saveCredentials(userDetails.getUsername(),
                body.get("clientId"), body.get("clientSecret")));
    }

    @DeleteMapping("/credentials")
    public ResponseEntity<Map<String, Object>> clearCredentials(@AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(googleCalendarService.clearCredentials(userDetails.getUsername()));
    }

    // ─── System-browser OAuth (desktop app) ─────────────────────────

    /** Returns the Google consent URL to open in the user's default browser. */
    @GetMapping("/oauth/start")
    public ResponseEntity<Map<String, String>> startOAuth(@AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(Map.of("url", googleCalendarService.buildOAuthStartUrl(userDetails.getUsername())));
    }

    /**
     * Google redirects the system browser here (unauthenticated; the one-time state identifies the user).
     * Responds with a small standalone HTML page.
     */
    @GetMapping(value = "/oauth/callback", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> oauthCallback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error) {
        String username = googleCalendarService.consumeOAuthState(state);

        if (error != null && !error.isBlank()) {
            if ("access_denied".equals(error)) {
                return oauthPage(HttpStatus.BAD_REQUEST, false, "Google Calendar wasn't connected",
                        "Access was denied. You can close this tab and try again from AlgoRecall if you change your mind.");
            }
            return oauthPage(HttpStatus.BAD_REQUEST, false, "Google Calendar wasn't connected",
                    "Google returned an error: " + (error.length() > 100 ? error.substring(0, 100) : error) + ". Close this tab and try again from AlgoRecall.");
        }
        if (username == null) {
            return oauthPage(HttpStatus.BAD_REQUEST, false, "This link has expired",
                    "The sign-in link is invalid or has expired. Close this tab and start the connection again from AlgoRecall.");
        }
        if (code == null || code.isBlank()) {
            return oauthPage(HttpStatus.BAD_REQUEST, false, "Google Calendar wasn't connected",
                    "Google didn't return an authorization code. Close this tab and try again from AlgoRecall.");
        }
        try {
            googleCalendarService.exchangeAuthCode(username, code, googleCalendarService.getOAuthRedirectUri());
        } catch (BadRequestException e) {
            return oauthPage(HttpStatus.BAD_REQUEST, false, "Google Calendar wasn't connected",
                    e.getMessage() + " Close this tab and try again from AlgoRecall.");
        } catch (Exception e) {
            log.error("Google Calendar OAuth callback failed for {}: {}", username, e.getMessage());
            return oauthPage(HttpStatus.INTERNAL_SERVER_ERROR, false, "Google Calendar wasn't connected",
                    "Something went wrong while connecting. Close this tab and try again from AlgoRecall.");
        }
        try {
            googleCalendarService.syncUnsyncedRevisions(username);
        } catch (Exception e) {
            log.warn("Initial calendar sync failed to start for {}: {}", username, e.getMessage());
        }
        return oauthPage(HttpStatus.OK, true, "Google Calendar connected",
                "Google Calendar connected — you can close this tab and return to AlgoRecall.");
    }

    /** Connection status, for polling while the user completes the browser flow. */
    @GetMapping("/status")
    public ResponseEntity<Map<String, Boolean>> calendarStatus(@AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(googleCalendarService.getStatus(userDetails.getUsername()));
    }

    private static ResponseEntity<String> oauthPage(HttpStatus status, boolean success, String title, String message) {
        String accent = success ? "#16a34a" : "#dc2626";
        String icon = success ? "&#10003;" : "&#33;";
        String html = """
                <!doctype html>
                <html lang="en">
                <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>%s · AlgoRecall</title>
                <style>
                  :root { color-scheme: light dark; --bg:#f6f7f9; --card:#ffffff; --fg:#111827; --muted:#4b5563; --border:#e5e7eb; }
                  @media (prefers-color-scheme: dark) {
                    :root { --bg:#0f1115; --card:#181b21; --fg:#f3f4f6; --muted:#9ca3af; --border:#2a2e37; }
                  }
                  * { box-sizing: border-box; }
                  body { margin:0; min-height:100vh; display:flex; align-items:center; justify-content:center; padding:16px;
                         background:var(--bg); color:var(--fg);
                         font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", system-ui, Roboto, sans-serif; }
                  .card { max-width:440px; width:100%%; background:var(--card); border:1px solid var(--border);
                          border-radius:14px; padding:32px 28px; text-align:center; }
                  .icon { width:52px; height:52px; border-radius:50%%; margin:0 auto 16px; display:flex; align-items:center;
                          justify-content:center; font-size:26px; font-weight:700; color:#fff; background:%s; }
                  h1 { font-size:20px; margin:0 0 8px; }
                  p { margin:0; color:var(--muted); line-height:1.5; font-size:15px; }
                </style>
                </head>
                <body>
                  <main class="card">
                    <div class="icon" aria-hidden="true">%s</div>
                    <h1>%s</h1>
                    <p>%s</p>
                  </main>
                </body>
                </html>
                """.formatted(escapeHtml(title), accent, icon, escapeHtml(title), escapeHtml(message));
        return ResponseEntity.status(status)
                .contentType(new MediaType(MediaType.TEXT_HTML, java.nio.charset.StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .body(html);
    }

    static String escapeHtml(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (char c : s.toCharArray()) {
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    @PostMapping("/disconnect")
    public ResponseEntity<Map<String, String>> disconnectCalendar(
            @AuthenticationPrincipal UserDetails userDetails) {
        googleCalendarService.disconnect(userDetails.getUsername());
        return ResponseEntity.ok(Map.of("message", "Google Calendar disconnected"));
    }

    @PostMapping("/sync")
    public ResponseEntity<List<CalendarEventResponse>> syncCalendar(
            @Valid @RequestBody CalendarSyncRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        List<CalendarEventResponse> events = googleCalendarService
                .syncRevisions(userDetails.getUsername(), request.getAccessToken());
        return ResponseEntity.ok(events);
    }

    @GetMapping("/events")
    public ResponseEntity<List<CalendarEventResponse>> getCalendarEvents(
            @AuthenticationPrincipal UserDetails userDetails) {
        List<CalendarEventResponse> events = googleCalendarService
                .getUserCalendarEvents(userDetails.getUsername());
        return ResponseEntity.ok(events);
    }

    @GetMapping("/revisions")
    public ResponseEntity<CalendarMonthResponse> getMonthRevisions(
            @RequestParam int month,
            @RequestParam int year,
            @AuthenticationPrincipal UserDetails userDetails) {
        CalendarMonthResponse response = revisionService
                .getRevisionsByMonth(userDetails.getUsername(), month, year);
        return ResponseEntity.ok(response);
    }
}
