package com.algorecall.service;

import com.algorecall.exception.BadRequestException;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.repository.RevisionScheduleRepository;
import com.algorecall.repository.UserPreferenceRepository;
import com.algorecall.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class GoogleCalendarOAuthTest {

    private final UserRepository userRepository = mock(UserRepository.class);
    private final UserPreferenceRepository userPreferenceRepository = mock(UserPreferenceRepository.class);
    private MutableClock clock;
    private GoogleCalendarService service;

    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-14T10:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @BeforeEach
    void setUp() {
        clock = new MutableClock();
        service = new GoogleCalendarService(mock(RevisionScheduleRepository.class), userRepository, userPreferenceRepository,
                new ObjectMapper(), mock(RestTemplate.class), clock, ZoneOffset.UTC, null);
        ReflectionTestUtils.setField(service, "clientId", "cid.apps.googleusercontent.com");
        ReflectionTestUtils.setField(service, "clientSecret", "sec");
        ReflectionTestUtils.setField(service, "oauthRedirectUri", "http://localhost:47822/api/calendar/oauth/callback");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(alice));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.empty());
    }

    private final User alice = User.builder().id(1L).username("alice").build();

    private static String param(UriComponents uri, String name) {
        return URLDecoder.decode(uri.getQueryParams().getFirst(name), StandardCharsets.UTF_8);
    }

    @Test
    void startUrl_containsRequiredParams_andStateIsSingleUse() {
        String url = service.buildOAuthStartUrl("alice");
        UriComponents uri = UriComponentsBuilder.fromUriString(url).build();

        assertThat(url).startsWith("https://accounts.google.com/o/oauth2/v2/auth?");
        assertThat(param(uri, "client_id")).isEqualTo("cid.apps.googleusercontent.com");
        assertThat(param(uri, "redirect_uri")).isEqualTo("http://localhost:47822/api/calendar/oauth/callback");
        assertThat(param(uri, "response_type")).isEqualTo("code");
        assertThat(param(uri, "scope")).isEqualTo("https://www.googleapis.com/auth/calendar.events");
        assertThat(param(uri, "access_type")).isEqualTo("offline");
        assertThat(param(uri, "prompt")).isEqualTo("consent");
        assertThat(param(uri, "include_granted_scopes")).isEqualTo("true");
        String state = param(uri, "state");
        assertThat(state).matches("[A-Za-z0-9_-]{43}");

        assertThat(service.consumeOAuthState(state)).isEqualTo("alice");
        assertThat(service.consumeOAuthState(state)).isNull();
        assertThat(service.consumeOAuthState("unknown")).isNull();
        assertThat(service.consumeOAuthState(null)).isNull();
    }

    @Test
    void state_expiresAfterTenMinutes() {
        String state = param(UriComponentsBuilder.fromUriString(service.buildOAuthStartUrl("alice")).build(), "state");
        clock.now = clock.now.plus(Duration.ofMinutes(10)).plusSeconds(1);
        assertThat(service.consumeOAuthState(state)).isNull();
    }

    @Test
    void start_withoutCredentials_throws() {
        ReflectionTestUtils.setField(service, "clientSecret", "");
        assertThatThrownBy(() -> service.buildOAuthStartUrl("alice"))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Add your Google OAuth client ID and secret first.");
    }

    @Test
    void usersOwnClientIsUsedInsteadOfTheServers() {
        ReflectionTestUtils.setField(service, "clientId", "");
        ReflectionTestUtils.setField(service, "clientSecret", "");
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(UserPreference.builder().user(alice)
                .googleClientId("mine.apps.googleusercontent.com").googleClientSecret("GOCSPX-abcdefghij").build()));

        String url = service.buildOAuthStartUrl("alice");

        assertThat(param(UriComponentsBuilder.fromUriString(url).build(), "client_id")).isEqualTo("mine.apps.googleusercontent.com");
        assertThat(service.getCredentialsInfo("alice"))
                .containsEntry("configured", true)
                .containsEntry("clientId", "mine.apps.googleusercontent.com")
                .containsEntry("secretHint", "…ghij")
                .containsEntry("redirectUri", "http://localhost:47822/api/calendar/oauth/callback");
    }

    @Test
    void saveCredentials_validatesAndDisconnectsWhenChanged() {
        UserPreference pref = UserPreference.builder().user(alice).googleRefreshToken("rt").calendarSync(true)
                .googleClientId("old.apps.googleusercontent.com").googleClientSecret("GOCSPX-oldsecret1").build();
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(pref));

        assertThatThrownBy(() -> service.saveCredentials("alice", "not-an-id", "GOCSPX-abcdefghij"))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("client ID");
        assertThatThrownBy(() -> service.saveCredentials("alice", "new.apps.googleusercontent.com", "short"))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("client secret");

        service.saveCredentials("alice", " new.apps.googleusercontent.com ", "GOCSPX-newsecret1");

        assertThat(pref.getGoogleClientId()).isEqualTo("new.apps.googleusercontent.com");
        assertThat(pref.getGoogleClientSecret()).isEqualTo("GOCSPX-newsecret1");
        assertThat(pref.getGoogleRefreshToken()).isNull();
        assertThat(pref.getCalendarSync()).isFalse();
    }

    @Test
    void saveCredentials_blankSecretKeepsTheSavedOne_andSameValuesStayConnected() {
        UserPreference pref = UserPreference.builder().user(alice).googleRefreshToken("rt")
                .googleClientId("same.apps.googleusercontent.com").googleClientSecret("GOCSPX-keepsecret").build();
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(pref));

        service.saveCredentials("alice", "same.apps.googleusercontent.com", "");

        assertThat(pref.getGoogleClientSecret()).isEqualTo("GOCSPX-keepsecret");
        assertThat(pref.getGoogleRefreshToken()).isEqualTo("rt");
    }

    @Test
    void clearCredentials_removesClientAndSignIn() {
        UserPreference pref = UserPreference.builder().user(alice).googleRefreshToken("rt")
                .googleClientId("x.apps.googleusercontent.com").googleClientSecret("GOCSPX-abcdefghij").build();
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(pref));

        service.clearCredentials("alice");

        assertThat(pref.getGoogleClientId()).isNull();
        assertThat(pref.getGoogleClientSecret()).isNull();
        assertThat(pref.getGoogleRefreshToken()).isNull();
    }

    @Test
    void status_reportsConnectionAndSync() {
        User user = User.builder().id(1L).username("alice").build();
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(
                UserPreference.builder().user(user).googleRefreshToken("rt").calendarSync(true).build()));

        Map<String, Boolean> status = service.getStatus("alice");

        assertThat(status).containsEntry("connected", true).containsEntry("calendarSync", true);
    }
}
