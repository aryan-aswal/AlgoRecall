package com.algorecall.controller;

import com.algorecall.dto.UserResponse;
import com.algorecall.dto.UserSettingsRequest;
import com.algorecall.dto.UserSettingsResponse;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.repository.UserPreferenceRepository;
import com.algorecall.repository.UserRepository;
import com.algorecall.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserControllerTest {

    @Mock private UserService userService;
    @Mock private UserRepository userRepository;
    @Mock private UserPreferenceRepository userPreferenceRepository;
    @Mock private com.algorecall.ai.ClaudeCodeCli claudeCodeCli;
    @Mock private UserDetails userDetails;

    @InjectMocks
    private UserController userController;

    private User mockUser;
    private UserPreference mockPref;

    @BeforeEach
    void setUp() {
        mockUser = User.builder().id(1L).username("alice").email("alice@mail.com").build();
        mockPref = UserPreference.builder()
                .id(1L).user(mockUser)
                .pushNotifications(false)
                .calendarSync(true).darkMode(false)
                .newProblemDuration(45).revisionDuration(30)
                .build();
    }

    @Test
    void getCurrentUser_returnsUser() {
        when(userDetails.getUsername()).thenReturn("alice");
        UserResponse resp = UserResponse.builder().username("alice").email("alice@mail.com").build();
        when(userService.getCurrentUser("alice")).thenReturn(resp);

        ResponseEntity<UserResponse> response = userController.getCurrentUser(userDetails);

        assertThat(response.getBody().getUsername()).isEqualTo("alice");
    }

    @Test
    void getSettings_existingPreference() {
        when(userDetails.getUsername()).thenReturn("alice");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(mockUser));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(mockPref));

        ResponseEntity<UserSettingsResponse> response = userController.getSettings(userDetails);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().isPushNotifications()).isFalse();
        assertThat(response.getBody().getNewProblemDuration()).isEqualTo(45);
    }

    @Test
    void getSettings_createsDefaultPreferenceWhenMissing() {
        when(userDetails.getUsername()).thenReturn("alice");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(mockUser));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.empty());
        when(userPreferenceRepository.save(any(UserPreference.class))).thenReturn(mockPref);

        ResponseEntity<UserSettingsResponse> response = userController.getSettings(userDetails);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(userPreferenceRepository).save(any(UserPreference.class));
    }

    @Test
    void getSettings_userNotFound_throws() {
        when(userDetails.getUsername()).thenReturn("ghost");
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userController.getSettings(userDetails))
                .isInstanceOf(UsernameNotFoundException.class);
    }

    @Test
    void updateSettings_updatesAllFields() {
        when(userDetails.getUsername()).thenReturn("alice");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(mockUser));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(mockPref));
        when(userPreferenceRepository.save(any())).thenReturn(mockPref);

        UserSettingsRequest request = UserSettingsRequest.builder()
                .pushNotifications(true)
                .darkMode(true).newProblemDuration(60).revisionDuration(15)
                .phoneNumber("+1234567890")
                .build();

        ResponseEntity<UserSettingsResponse> response = userController.updateSettings(request, userDetails);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(userPreferenceRepository).save(any());
        verify(userRepository).save(mockUser); // phone updated on User
        assertThat(mockUser.getPhoneNumber()).isEqualTo("+1234567890");
    }

    @Test
    void updateSettings_partialUpdate_onlyChangesProvided() {
        when(userDetails.getUsername()).thenReturn("alice");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(mockUser));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(mockPref));
        when(userPreferenceRepository.save(any())).thenReturn(mockPref);

        UserSettingsRequest request = UserSettingsRequest.builder()
                .darkMode(true).build(); // only darkMode set

        ResponseEntity<UserSettingsResponse> response = userController.updateSettings(request, userDetails);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(userRepository, never()).save(any()); // phone not provided, user not saved
    }

    @Test
    void getSettings_googleCalendarConnected_flag() {
        mockPref.setGoogleRefreshToken("refresh-token-xyz");
        when(userDetails.getUsername()).thenReturn("alice");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(mockUser));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(mockPref));

        ResponseEntity<UserSettingsResponse> response = userController.getSettings(userDetails);

        assertThat(response.getBody().isGoogleCalendarConnected()).isTrue();
    }

    @Test
    void getSettings_aiDefaults_neverExposeKey() {
        mockPref.setAiApiKey("sk-secret");
        when(userDetails.getUsername()).thenReturn("alice");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(mockUser));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(mockPref));

        UserSettingsResponse body = userController.getSettings(userDetails).getBody();

        assertThat(body.getAiProvider()).isEqualTo("gemini");
        assertThat(body.getAiModel()).isEqualTo("gemini-flash-latest");
        assertThat(body.getAiBaseUrl()).isNull();
        assertThat(body.isAiConfigured()).isTrue();
        assertThat(body.toString()).doesNotContain("sk-secret");
    }

    @Test
    void updateSettings_aiFields_setClearAndKeepKey() {
        when(userDetails.getUsername()).thenReturn("alice");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(mockUser));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(mockPref));
        when(userPreferenceRepository.save(any())).thenReturn(mockPref);

        UserSettingsResponse body = userController.updateSettings(UserSettingsRequest.builder()
                .aiProvider("OpenAI").aiApiKey(" key-1 ").aiModel("").aiBaseUrl("https://openrouter.ai/api/v1/")
                .build(), userDetails).getBody();

        assertThat(mockPref.getAiProvider()).isEqualTo("openai");
        assertThat(mockPref.getAiApiKey()).isEqualTo("key-1");
        assertThat(mockPref.getAiBaseUrl()).isEqualTo("https://openrouter.ai/api/v1");
        assertThat(body.getAiModel()).isEqualTo("gpt-4o-mini");
        assertThat(body.getAiBaseUrl()).isEqualTo("https://openrouter.ai/api/v1");
        assertThat(body.isAiConfigured()).isTrue();

        // null = unchanged
        userController.updateSettings(UserSettingsRequest.builder().darkMode(true).build(), userDetails);
        assertThat(mockPref.getAiApiKey()).isEqualTo("key-1");

        // "" clears
        body = userController.updateSettings(UserSettingsRequest.builder().aiApiKey("").aiBaseUrl("").build(), userDetails).getBody();
        assertThat(mockPref.getAiApiKey()).isNull();
        assertThat(body.isAiConfigured()).isFalse();
        assertThat(body.getAiBaseUrl()).isNull(); // provider default → null
        assertThat(body.getAiKeyHint()).isNull();
    }

    @Test
    void updateSettings_claudeProvider_defaultsAndKeyHint() {
        when(userDetails.getUsername()).thenReturn("alice");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(mockUser));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(mockPref));
        when(userPreferenceRepository.save(any())).thenReturn(mockPref);

        UserSettingsResponse body = userController.updateSettings(UserSettingsRequest.builder()
                .aiProvider("Claude").aiApiKey("sk-ant-api03-xyza1B2").build(), userDetails).getBody();

        assertThat(mockPref.getAiProvider()).isEqualTo("claude");
        assertThat(body.getAiProvider()).isEqualTo("claude");
        assertThat(body.getAiModel()).isEqualTo("claude-opus-5-5");
        assertThat(body.getAiBaseUrl()).isNull();
        assertThat(body.getAiKeyHint()).isEqualTo("\u2026a1B2");
        assertThat(body.toString()).doesNotContain("sk-ant-api03");

        body = userController.updateSettings(UserSettingsRequest.builder()
                .aiBaseUrl("http://localhost:9000/").build(), userDetails).getBody();
        assertThat(body.getAiBaseUrl()).isEqualTo("http://localhost:9000");
    }

    @Test
    void updateSettings_claudeCodeProvider_configuredWhenCliFound_andCliPathSetClear() {
        when(userDetails.getUsername()).thenReturn("alice");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(mockUser));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(mockPref));
        when(userPreferenceRepository.save(any())).thenReturn(mockPref);
        when(claudeCodeCli.detect("/opt/homebrew/bin/claude")).thenReturn(
                new com.algorecall.ai.ClaudeCodeCli.Status(true, "/opt/homebrew/bin/claude", "2.1.288 (Claude Code)", null));
        when(claudeCodeCli.detect(null)).thenReturn(
                new com.algorecall.ai.ClaudeCodeCli.Status(false, null, null, "not found"));

        UserSettingsResponse body = userController.updateSettings(UserSettingsRequest.builder()
                .aiProvider("claude-code").aiCliPath(" /opt/homebrew/bin/claude ").build(), userDetails).getBody();

        assertThat(mockPref.getAiProvider()).isEqualTo("claude-code");
        assertThat(mockPref.getAiCliPath()).isEqualTo("/opt/homebrew/bin/claude");
        assertThat(body.getAiProvider()).isEqualTo("claude-code");
        assertThat(body.getAiModel()).isEqualTo("sonnet");
        assertThat(body.getAiCliPath()).isEqualTo("/opt/homebrew/bin/claude");
        assertThat(body.getAiBaseUrl()).isNull();
        assertThat(body.isAiConfigured()).isTrue(); // no key needed

        body = userController.updateSettings(UserSettingsRequest.builder().aiCliPath("").build(), userDetails).getBody();
        assertThat(mockPref.getAiCliPath()).isNull();
        assertThat(body.getAiCliPath()).isNull();
        assertThat(body.isAiConfigured()).isFalse(); // CLI not found

        assertThatThrownBy(() -> userController.updateSettings(
                UserSettingsRequest.builder().aiCliPath("bin/claude").build(), userDetails))
                .isInstanceOf(com.algorecall.exception.BadRequestException.class);
    }

    @Test
    void updateSettings_invalidAiProvider_rejectedBeforeSaving() {
        when(userDetails.getUsername()).thenReturn("alice");
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(mockUser));

        assertThatThrownBy(() -> userController.updateSettings(
                UserSettingsRequest.builder().aiProvider("mistral").build(), userDetails))
                .isInstanceOf(com.algorecall.exception.BadRequestException.class);
        verify(userPreferenceRepository, never()).save(any());
    }
}
