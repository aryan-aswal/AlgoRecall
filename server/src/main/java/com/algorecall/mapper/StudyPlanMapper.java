package com.algorecall.mapper;

import com.algorecall.dto.ProblemResponse;
import com.algorecall.dto.StudyPlanProblemResponse;
import com.algorecall.dto.StudyPlanRequest;
import com.algorecall.dto.StudyPlanResponse;
import com.algorecall.dto.UpdateStudyPlanRequest;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.StudyPlan;
import com.algorecall.model.StudyPlanProblem;
import com.algorecall.model.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class StudyPlanMapper {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final ProblemMapper problemMapper;

    public StudyPlan toEntity(StudyPlanRequest request, User user) {
        StudyPlan.StudyPlanBuilder builder = StudyPlan.builder()
                .name(request.getName())
                .description(request.getDescription())
                .user(user);

        if (request.getRevisionIntervals() != null && !request.getRevisionIntervals().isEmpty()) {
            builder.revisionIntervals(formatIntervals(request.getRevisionIntervals()));
        }

        if (request.getReminderTime() != null && !request.getReminderTime().isBlank()) {
            builder.reminderTime(LocalTime.parse(request.getReminderTime(), HH_MM));
        }

        return builder.build();
    }

    public StudyPlanResponse toResponse(StudyPlan plan) {
        List<StudyPlanProblemResponse> problems = plan.getProblems() != null
                ? plan.getProblems().stream().map(this::toProblemResponse).toList()
                : Collections.emptyList();

        LocalDate firstDate = null;
        LocalDate lastDate = null;
        if (plan.getProblems() != null) {
            for (StudyPlanProblem spp : plan.getProblems()) {
                LocalDate d = spp.getDateAdded();
                if (d == null) continue;
                if (firstDate == null || d.isBefore(firstDate)) firstDate = d;
                if (lastDate == null || d.isAfter(lastDate)) lastDate = d;
            }
        }

        String reminderTime = plan.getReminderTime() != null
                ? plan.getReminderTime().format(HH_MM)
                : null;

        return StudyPlanResponse.builder()
                .id(plan.getId())
                .name(plan.getName())
                .description(plan.getDescription())
                .userId(plan.getUser().getId())
                .username(plan.getUser().getUsername())
                .problems(problems)
                .revisionIntervals(parseIntervals(plan.getRevisionIntervals()))
                .reminderTime(reminderTime)
                .firstDate(firstDate)
                .lastDate(lastDate)
                .createdAt(plan.getCreatedAt())
                .updatedAt(plan.getUpdatedAt())
                .build();
    }

    /** Catalog fields (id = problem id) plus this plan entry's progress. */
    public StudyPlanProblemResponse toProblemResponse(StudyPlanProblem spp) {
        ProblemResponse p = problemMapper.toResponse(spp.getProblem());
        List<RevisionSchedule> revisions = spp.getRevisionSchedules() != null
                ? spp.getRevisionSchedules() : Collections.emptyList();

        int completed = 0;
        LocalDate nextPending = null;
        RevisionSchedule first = null;
        for (RevisionSchedule rs : revisions) {
            if (rs.getStatus() == RevisionSchedule.Status.COMPLETED) completed++;
            if (rs.getStatus() == RevisionSchedule.Status.PENDING && rs.getScheduledDate() != null
                    && (nextPending == null || rs.getScheduledDate().isBefore(nextPending))) {
                nextPending = rs.getScheduledDate();
            }
            if (rs.getRevisionNumber() != null
                    && (first == null || rs.getRevisionNumber() < first.getRevisionNumber())) {
                first = rs;
            }
        }
        boolean started = first != null && first.getStatus() != RevisionSchedule.Status.PENDING;

        return StudyPlanProblemResponse.builder()
                .id(p.getId())
                .title(p.getTitle())
                .problemNumber(p.getProblemNumber())
                .url(p.getUrl())
                .platform(p.getPlatform())
                .difficulty(p.getDifficulty())
                .topicTags(p.getTopicTags())
                .notes(p.getNotes())
                .createdAt(p.getCreatedAt())
                .dateAdded(spp.getDateAdded())
                .studyPlanProblemId(spp.getId())
                .scheduledDate(spp.getDateAdded())
                .completedRevisions(completed)
                .totalRevisions(revisions.size())
                .started(started)
                .nextRevisionDate(nextPending)
                .build();
    }

    /**
     * Applies the non-null fields of a partial update. Intervals are stored normalized
     * (sorted, distinct); an empty reminderTime clears the reminder.
     */
    public void updateEntity(StudyPlan plan, UpdateStudyPlanRequest request) {
        if (request.getName() != null) {
            plan.setName(request.getName().trim());
        }
        if (request.getDescription() != null) {
            plan.setDescription(request.getDescription());
        }
        if (request.getRevisionIntervals() != null && !request.getRevisionIntervals().isEmpty()) {
            plan.setRevisionIntervals(formatIntervals(request.getRevisionIntervals().stream()
                    .filter(Objects::nonNull).distinct().sorted().toList()));
        }
        if (request.getReminderTime() != null) {
            plan.setReminderTime(request.getReminderTime().isBlank()
                    ? null
                    : LocalTime.parse(request.getReminderTime().trim(), HH_MM));
        }
    }

    public static String formatIntervals(List<Integer> intervals) {
        return intervals.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    /** Parses the stored comma-separated intervals (invalid tokens ignored); null when nothing is stored. */
    public static List<Integer> parseIntervals(String stored) {
        if (stored == null || stored.isBlank()) return null;
        List<Integer> result = new ArrayList<>();
        for (String token : stored.split(",")) {
            String t = token.trim();
            if (t.isEmpty()) continue;
            try {
                result.add(Integer.parseInt(t));
            } catch (NumberFormatException ignored) {
                // skip corrupt token
            }
        }
        return result.isEmpty() ? null : result;
    }

}
