package com.algorecall.controller;

import com.algorecall.dto.AddProblemToStudyPlanRequest;
import com.algorecall.dto.BatchAddProblemsRequest;
import com.algorecall.dto.BatchAddProblemsResponse;
import com.algorecall.dto.ImportPreviewResponse;
import com.algorecall.dto.ImportStudyPlanRequest;
import com.algorecall.dto.MoveStudyPlanProblemRequest;
import com.algorecall.dto.StudyPlanRequest;
import com.algorecall.dto.StudyPlanResponse;
import com.algorecall.dto.UpdateStudyPlanRequest;
import com.algorecall.service.StudyPlanService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/study-plans")
@RequiredArgsConstructor
public class StudyPlanController {

    private final StudyPlanService studyPlanService;

    @GetMapping
    public ResponseEntity<List<StudyPlanResponse>> getMyPlans(
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(studyPlanService.getPlansByUsername(userDetails.getUsername()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<StudyPlanResponse> getPlanById(
            @PathVariable Long id,
            @AuthenticationPrincipal UserDetails userDetails) {
        StudyPlanResponse plan = studyPlanService.getPlanById(id);
        verifyPlanOwnership(plan, userDetails);
        return ResponseEntity.ok(plan);
    }

    @PostMapping
    public ResponseEntity<StudyPlanResponse> createPlan(
            @Valid @RequestBody StudyPlanRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        StudyPlanResponse response = studyPlanService.createPlan(request, userDetails.getUsername());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /** Partial update; changing revisionIntervals reschedules future pending revisions. */
    @PutMapping("/{id}")
    public ResponseEntity<StudyPlanResponse> updatePlan(
            @PathVariable Long id,
            @Valid @RequestBody UpdateStudyPlanRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        // Ownership is enforced inside the service.
        return ResponseEntity.ok(studyPlanService.updatePlan(id, request, userDetails.getUsername()));
    }

    /** Validates and resolves a JSON plan (format version 1) without writing anything. */
    @PostMapping("/import/preview")
    public ResponseEntity<ImportPreviewResponse> previewImport(
            @RequestBody ImportStudyPlanRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(studyPlanService.previewImport(request));
    }

    /** Creates a plan from a JSON import (format version 1). */
    @PostMapping("/import")
    public ResponseEntity<StudyPlanResponse> importPlan(
            @RequestBody ImportStudyPlanRequest request,
            @RequestParam(defaultValue = "false") boolean skipUnresolved,
            @AuthenticationPrincipal UserDetails userDetails) {
        StudyPlanResponse response = studyPlanService.importPlan(request, skipUnresolved, userDetails.getUsername());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /** Moves a not-yet-started problem (by study-plan-problem id) to a new start date. */
    @PatchMapping("/{planId}/problems/{sppId}")
    public ResponseEntity<StudyPlanResponse> moveProblem(
            @PathVariable Long planId,
            @PathVariable Long sppId,
            @Valid @RequestBody MoveStudyPlanProblemRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        // Ownership is enforced inside the service.
        return ResponseEntity.ok(studyPlanService.moveProblem(planId, sppId, request.getDate(),
                userDetails.getUsername()));
    }

    /** Adds several catalog problems with optional start dates. */
    @PostMapping("/{planId}/problems/batch")
    public ResponseEntity<BatchAddProblemsResponse> addProblemsBatch(
            @PathVariable Long planId,
            @Valid @RequestBody BatchAddProblemsRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        // Ownership is enforced inside the service.
        return ResponseEntity.ok(studyPlanService.addProblemsBatch(planId, request, userDetails.getUsername()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deletePlan(
            @PathVariable Long id,
            @AuthenticationPrincipal UserDetails userDetails) {
        verifyPlanOwnership(studyPlanService.getPlanById(id), userDetails);
        studyPlanService.deletePlan(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/problems")
    public ResponseEntity<StudyPlanResponse> addProblemToPlan(
            @PathVariable Long id,
            @Valid @RequestBody AddProblemToStudyPlanRequest request,
            @AuthenticationPrincipal UserDetails userDetails) {
        // Ownership (plan must belong to the caller) is enforced inside the service.
        return ResponseEntity.ok(studyPlanService.addProblemToPlan(id, request, userDetails.getUsername()));
    }

    @DeleteMapping("/{planId}/problems/{problemId}")
    public ResponseEntity<StudyPlanResponse> removeProblemFromPlan(
            @PathVariable Long planId,
            @PathVariable Long problemId,
            @AuthenticationPrincipal UserDetails userDetails) {
        verifyPlanOwnership(studyPlanService.getPlanById(planId), userDetails);
        return ResponseEntity.ok(studyPlanService.removeProblemFromPlan(planId, problemId));
    }

    private void verifyPlanOwnership(StudyPlanResponse plan, UserDetails userDetails) {
        // Fail closed: a plan without a resolvable owner is never accessible.
        if (plan.getUsername() == null || !plan.getUsername().equals(userDetails.getUsername())) {
            throw new AccessDeniedException("You do not have access to this study plan");
        }
    }
}
