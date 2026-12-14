package com.algorecall.profiles;

import com.algorecall.profiles.ProfileDtos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

/** Linked coding profiles (LeetCode, GeeksforGeeks): stats, auto-completion and history import. */
@RestController
@RequestMapping("/api/profiles")
@RequiredArgsConstructor
public class ProfileController {

    private final ProfileService profileService;
    private final ProfileSyncService profileSyncService;
    private final SolvedHistoryService solvedHistoryService;
    private final HistoryImportService historyImportService;
    private final ProfileQueryRepository profileQueryRepository;
    private final ProfileCaches caches;

    @GetMapping
    public ProfilesResponse get(@AuthenticationPrincipal UserDetails user) {
        return profileService.get(user.getUsername());
    }

    @PutMapping
    public ProfilesResponse update(@RequestBody UpdateProfilesRequest request,
                                   @AuthenticationPrincipal UserDetails user) {
        return profileService.update(user.getUsername(), request);
    }

    /** {@code refresh=true} skips the 10-minute cache and fetches live data from the sites. */
    @GetMapping("/stats")
    public StatsResponse stats(@RequestParam(defaultValue = "false") boolean refresh,
                               @AuthenticationPrincipal UserDetails user) {
        if (refresh) caches.invalidate(profileService.loadUser(user.getUsername()).getId());
        return profileService.stats(user.getUsername());
    }

    @PostMapping("/sync")
    public SyncResponse sync(@AuthenticationPrincipal UserDetails user) {
        return profileSyncService.sync(user.getUsername());
    }

    /** Recent tasks marked done automatically from LeetCode / GeeksforGeeks. */
    @GetMapping("/activity")
    public java.util.List<ProfileDtos.ActivityItem> activity(@AuthenticationPrincipal UserDetails user) {
        Long userId = profileService.loadUser(user.getUsername()).getId();
        return profileQueryRepository.findAutoCompleted(userId, org.springframework.data.domain.PageRequest.of(0, 30)).stream()
                .map(rs -> new ProfileDtos.ActivityItem(rs.getId(), rs.getProblem().getTitle(), rs.getCompletedVia(),
                        rs.getRevisionNumber(), rs.getCompletedAt(), rs.getStudyPlanProblem().getStudyPlan().getName(),
                        rs.getStudyPlanProblem().getStudyPlan().getId(), rs.getProblem().getUrl(),
                        rs.getProblem().getDifficulty() == null ? null : rs.getProblem().getDifficulty().toString()))
                .toList();
    }

    @GetMapping("/history")
    public HistoryResponse history(@RequestParam("platform") String platform,
                                   @RequestParam(defaultValue = "false") boolean refresh,
                                   @AuthenticationPrincipal UserDetails user) {
        if (refresh) caches.invalidate(profileService.loadUser(user.getUsername()).getId());
        return solvedHistoryService.history(user.getUsername(), platform);
    }

    @PostMapping("/import-history")
    public ResponseEntity<ImportHistoryResponse> importHistory(@RequestBody ImportHistoryRequest request,
                                                               @AuthenticationPrincipal UserDetails user) {
        return ResponseEntity.status(HttpStatus.CREATED).body(historyImportService.importHistory(user.getUsername(), request));
    }
}
