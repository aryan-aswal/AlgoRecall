package com.algorecall.controller;

import com.algorecall.exception.ConflictException;
import com.algorecall.exception.NotFoundException;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.repository.RevisionScheduleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/revisions")
@RequiredArgsConstructor
public class RevisionController {

    private final RevisionScheduleRepository revisionScheduleRepository;
    private final Clock clock;

    @PatchMapping("/{id}/complete")
    public ResponseEntity<Map<String, String>> completeRevision(
            @PathVariable Long id,
            @AuthenticationPrincipal UserDetails userDetails) {
        RevisionSchedule rs = revisionScheduleRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Revision not found"));
        verifyOwnership(rs, userDetails);
        requirePending(rs);
        LocalDate today = LocalDate.now(clock);
        if (rs.getScheduledDate().isAfter(today)) {
            throw new ConflictException("Cannot complete a revision scheduled in the future");
        }
        markCompleted(rs, today);
        return ResponseEntity.ok(Map.of("status", "COMPLETED"));
    }

    @PatchMapping("/{id}/skip")
    public ResponseEntity<Map<String, String>> skipRevision(
            @PathVariable Long id,
            @AuthenticationPrincipal UserDetails userDetails) {
        RevisionSchedule rs = revisionScheduleRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Revision not found"));
        verifyOwnership(rs, userDetails);
        requirePending(rs);
        rs.setStatus(RevisionSchedule.Status.SKIPPED);
        revisionScheduleRepository.save(rs);
        return ResponseEntity.ok(Map.of("status", "SKIPPED"));
    }

    @PatchMapping("/study-plan-problem/{sppId}/complete")
    public ResponseEntity<Map<String, String>> completeByStudyPlanProblem(
            @PathVariable Long sppId,
            @AuthenticationPrincipal UserDetails userDetails) {
        LocalDate today = LocalDate.now(clock);
        RevisionSchedule rs = findNextDuePending(sppId, userDetails, today);
        markCompleted(rs, today);
        return ResponseEntity.ok(Map.of("status", "COMPLETED"));
    }

    @PatchMapping("/study-plan-problem/{sppId}/skip")
    public ResponseEntity<Map<String, String>> skipByStudyPlanProblem(
            @PathVariable Long sppId,
            @AuthenticationPrincipal UserDetails userDetails) {
        RevisionSchedule rs = findNextDuePending(sppId, userDetails, LocalDate.now(clock));
        rs.setStatus(RevisionSchedule.Status.SKIPPED);
        revisionScheduleRepository.save(rs);
        return ResponseEntity.ok(Map.of("status", "SKIPPED"));
    }

    /**
     * Lowest-numbered PENDING revision of the study-plan problem that is due (scheduled on or before today).
     */
    private RevisionSchedule findNextDuePending(Long sppId, UserDetails userDetails, LocalDate today) {
        List<RevisionSchedule> schedules = revisionScheduleRepository.findByStudyPlanProblemId(sppId);
        if (schedules.isEmpty()) {
            throw new NotFoundException("No pending revision found for this problem");
        }
        verifyOwnership(schedules.get(0), userDetails);
        return schedules.stream()
                .filter(s -> s.getStatus() == RevisionSchedule.Status.PENDING)
                .filter(s -> s.getScheduledDate() != null && !s.getScheduledDate().isAfter(today))
                .min(Comparator.comparingInt(RevisionSchedule::getRevisionNumber))
                .orElseThrow(() -> new ConflictException("No pending revision due for this problem"));
    }

    private void markCompleted(RevisionSchedule rs, LocalDate today) {
        rs.setStatus(RevisionSchedule.Status.COMPLETED);
        rs.setCompletedAt(today);
        revisionScheduleRepository.save(rs);
    }

    private void requirePending(RevisionSchedule rs) {
        if (rs.getStatus() != RevisionSchedule.Status.PENDING) {
            throw new ConflictException("Revision is already " + rs.getStatus().name().toLowerCase());
        }
    }

    private void verifyOwnership(RevisionSchedule rs, UserDetails userDetails) {
        if (rs.getUser() == null || !rs.getUser().getUsername().equals(userDetails.getUsername())) {
            throw new AccessDeniedException("You do not have access to this revision");
        }
    }
}
