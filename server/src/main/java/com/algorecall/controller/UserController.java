package com.algorecall.controller;

import com.algorecall.ai.AiSettings;
import com.algorecall.ai.ClaudeCodeCli;
import com.algorecall.dto.UpdateProfileRequest;
import com.algorecall.dto.UserResponse;
import com.algorecall.dto.UserSettingsRequest;
import com.algorecall.dto.UserSettingsResponse;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.repository.UserPreferenceRepository;
import com.algorecall.repository.UserRepository;
import com.algorecall.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;
    private final UserRepository userRepository;
    private final UserPreferenceRepository userPreferenceRepository;
    private final ClaudeCodeCli claudeCodeCli;

    @GetMapping("/me")
    public ResponseEntity<UserResponse> getCurrentUser(@AuthenticationPrincipal UserDetails userDetails) {
        UserResponse response = userService.getCurrentUser(userDetails.getUsername());
        return ResponseEntity.ok(response);
    }

    @PutMapping("/me")
    public ResponseEntity<UserResponse> updateProfile(
            @Valid @RequestBody UpdateProfileRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(userService.updateProfile(userDetails.getUsername(), request));
    }

    @GetMapping("/settings")
    public ResponseEntity<UserSettingsResponse> getSettings(
            @AuthenticationPrincipal UserDetails userDetails) {
        User user = userRepository.findByUsername(userDetails.getUsername())
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        UserPreference pref = getOrCreatePreference(user);

        return ResponseEntity.ok(buildSettingsResponse(user, pref));
    }

    @PutMapping("/settings")
    public ResponseEntity<UserSettingsResponse> updateSettings(
            @Valid @RequestBody UserSettingsRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        User user = userRepository.findByUsername(userDetails.getUsername())
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        // Validate AI inputs before mutating anything.
        String aiProvider = request.getAiProvider() != null ? AiSettings.normalizeProviderInput(request.getAiProvider()) : null;
        String aiBaseUrl = request.getAiBaseUrl() != null ? AiSettings.normalizeBaseUrlInput(request.getAiBaseUrl()) : null;
        String aiCliPath = request.getAiCliPath() != null ? AiSettings.normalizeCliPathInput(request.getAiCliPath()) : null;

        UserPreference pref = getOrCreatePreference(user);

        // Update toggles
        if (request.getPushNotifications() != null) pref.setPushNotifications(request.getPushNotifications());
        if (request.getCalendarSync() != null) pref.setCalendarSync(request.getCalendarSync());
        if (request.getDarkMode() != null) pref.setDarkMode(request.getDarkMode());

        // Update durations
        if (request.getNewProblemDuration() != null) pref.setNewProblemDuration(request.getNewProblemDuration());
        if (request.getRevisionDuration() != null) pref.setRevisionDuration(request.getRevisionDuration());

        // Update FCM token

        // AI provider settings: null = unchanged, "" = clear (back to default). The key is write-only.
        if (request.getAiProvider() != null) pref.setAiProvider(aiProvider);
        if (request.getAiApiKey() != null) {
            String key = request.getAiApiKey().trim();
            pref.setAiApiKey(key.isEmpty() ? null : key);
        }
        if (request.getAiModel() != null) {
            String model = request.getAiModel().trim();
            pref.setAiModel(model.isEmpty() ? null : model);
        }
        if (request.getAiBaseUrl() != null) pref.setAiBaseUrl(aiBaseUrl);
        if (request.getAiCliPath() != null) pref.setAiCliPath(aiCliPath);

        // Update phone on User entity
        if (request.getPhoneNumber() != null) {
            user.setPhoneNumber(request.getPhoneNumber());
            userRepository.save(user);
        }

        userPreferenceRepository.save(pref);

        return ResponseEntity.ok(buildSettingsResponse(user, pref));
    }

    /**
     * Returns the user's preferences, creating them if missing. Two concurrent first loads can
     * both try to insert (user_id is unique); the loser re-reads the row the winner created.
     */
    private UserPreference getOrCreatePreference(User user) {
        return userPreferenceRepository.findByUserId(user.getId())
                .orElseGet(() -> {
                    try {
                        return userPreferenceRepository.save(UserPreference.builder().user(user).build());
                    } catch (DataIntegrityViolationException e) {
                        return userPreferenceRepository.findByUserId(user.getId()).orElseThrow(() -> e);
                    }
                });
    }

    private UserSettingsResponse buildSettingsResponse(User user, UserPreference pref) {
        AiSettings ai = AiSettings.from(pref);
        return UserSettingsResponse.builder()
                .username(user.getUsername())
                .email(user.getEmail())
                .phoneNumber(user.getPhoneNumber())
                .pushNotifications(pref.getPushNotifications())
                .calendarSync(pref.getCalendarSync())
                .darkMode(pref.getDarkMode())
                .newProblemDuration(pref.getNewProblemDuration())
                .revisionDuration(pref.getRevisionDuration())
                .googleCalendarConnected(pref.getGoogleRefreshToken() != null && !pref.getGoogleRefreshToken().isBlank())
                .aiProvider(ai.provider())
                .aiModel(ai.model())
                .aiBaseUrl(ai.customBaseUrl())
                // Claude Code needs no key; it's ready when the CLI is installed and runs (cached detection).
                .aiConfigured(ai.isClaudeCode() ? claudeCodeCli.detect(ai.cliPath()).found() : ai.configured())
                .aiKeyHint(ai.keyHint())
                .aiCliPath(ai.cliPath())
                .build();
    }
}
