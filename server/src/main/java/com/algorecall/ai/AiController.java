package com.algorecall.ai;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiController {

    private final AiStudyPlanService aiStudyPlanService;

    /** Supported providers and suggested models for the settings UI. */
    @GetMapping("/providers")
    public ResponseEntity<List<AiProviderCatalog.Provider>> providers() {
        return ResponseEntity.ok(AiProviderCatalog.PROVIDERS);
    }

    /**
     * Whether the local Claude Code CLI was found and runs. Uses the saved path override unless
     * {@code path} is given; {@code refresh=true} skips the one-minute detection cache.
     */
    @GetMapping("/claude-code/status")
    public ResponseEntity<ClaudeCodeCli.Status> claudeCodeStatus(
            @RequestParam(required = false) String path,
            @RequestParam(defaultValue = "false") boolean refresh,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(aiStudyPlanService.claudeCodeStatus(userDetails.getUsername(), path, refresh));
    }

    /**
     * Verifies provider/key/model/base URL with a tiny request. The optional body lets the UI test
     * values before saving; missing fields fall back to the saved settings. 400 with the reason on failure.
     */
    @PostMapping("/test")
    public ResponseEntity<Map<String, Object>> test(
            @Valid @RequestBody(required = false) AiTestRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(aiStudyPlanService.testConnection(userDetails.getUsername(), request));
    }

    /** Generates plan JSON in the import format. Does not write anything. */
    @PostMapping("/study-plan")
    public ResponseEntity<AiStudyPlanResponse> generateStudyPlan(
            @Valid @RequestBody AiStudyPlanRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(aiStudyPlanService.generate(userDetails.getUsername(), request));
    }
}
