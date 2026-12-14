package com.algorecall.problems;

import com.algorecall.exception.NotFoundException;
import com.algorecall.mapper.ProblemMapper;
import com.algorecall.model.Problem;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.User;
import com.algorecall.problems.ProblemDetailDtos.Content;
import com.algorecall.problems.ProblemDetailDtos.Detail;
import com.algorecall.problems.ProblemDetailDtos.ScheduleItem;
import com.algorecall.problems.ProblemDetailDtos.Similar;
import com.algorecall.profiles.ProfileFetchException;
import com.algorecall.repository.ProblemRepository;
import com.algorecall.repository.RevisionScheduleRepository;
import com.algorecall.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * The problem detail page: the statement from the problem's site (saved so it also works offline),
 * plus the user's attempts of it.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProblemDetailService {

    /** A saved statement older than this is refreshed on the next visit (falling back to it when offline). */
    static final Duration REFRESH_AFTER = Duration.ofDays(7);
    static final String UNSUPPORTED = "Problem statements are available for LeetCode and GeeksforGeeks problems.";

    private final ProblemRepository problemRepository;
    private final ProblemContentRepository contentRepository;
    private final RevisionScheduleRepository revisionRepository;
    private final UserRepository userRepository;
    private final ProblemContentClient client;
    private final ProblemMapper problemMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public Detail detail(String username, Long problemId, boolean refresh) {
        User user = loadUser(username);
        Problem problem = loadProblem(problemId);

        ContentResult c = content(problem, refresh);
        Content content = c.content() == null ? null : withCatalogLinks(c.content());

        List<ScheduleItem> schedule = revisionRepository.findByUserIdAndProblemIdFetched(user.getId(), problemId).stream()
                .map(r -> new ScheduleItem(r.getId(), r.getRevisionNumber() == null ? 0 : r.getRevisionNumber(),
                        r.getScheduledDate(), r.getStatus().name(), r.getCompletedAt(),
                        r.getStudyPlanProblem() != null && r.getStudyPlanProblem().getStudyPlan() != null
                                ? r.getStudyPlanProblem().getStudyPlan().getName() : null))
                .toList();

        return new Detail(problemMapper.toResponse(problem), content, c.fetchedAt(), c.stale(), c.error(), schedule);
    }

    /** The statement for prompts: saved copy if any, else fetched; null when unavailable. */
    Content contentForPrompt(Problem problem) {
        return content(problem, false).content();
    }

    Problem loadProblem(Long problemId) {
        return problemRepository.findById(problemId)
                .orElseThrow(() -> new NotFoundException("Problem not found"));
    }

    User loadUser(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
    }

    record ContentResult(Content content, LocalDateTime fetchedAt, boolean stale, String error) {
    }

    private ContentResult content(Problem problem, boolean refresh) {
        String platform = problem.getPlatform() == null ? "" : problem.getPlatform().toUpperCase(java.util.Locale.ROOT);
        String slug = problem.getSlug() != null && !problem.getSlug().isBlank()
                ? problem.getSlug() : ProblemContentClient.slugFromUrl(problem.getUrl());
        boolean supported = ("LEETCODE".equals(platform) || "GFG".equals(platform)) && slug != null;

        ProblemContent saved = contentRepository.findById(problem.getId()).orElse(null);
        Content savedContent = saved == null ? null : decode(saved.getPayload());
        LocalDateTime now = LocalDateTime.now(clock);
        boolean fresh = savedContent != null
                && Duration.between(saved.getFetchedAt(), now).compareTo(REFRESH_AFTER) < 0;
        if (savedContent != null && (fresh || !supported) && !refresh) {
            return new ContentResult(savedContent, saved.getFetchedAt(), false, null);
        }
        if (!supported) {
            return new ContentResult(null, null, false, UNSUPPORTED);
        }

        try {
            Content fetched = "LEETCODE".equals(platform) ? client.fetchLeetCode(slug) : client.fetchGfg(slug);
            contentRepository.save(ProblemContent.builder()
                    .problemId(problem.getId())
                    .payload(objectMapper.writeValueAsString(fetched))
                    .fetchedAt(now)
                    .build());
            return new ContentResult(fetched, now, false, null);
        } catch (ProfileFetchException e) {
            if (savedContent != null) {
                return new ContentResult(savedContent, saved.getFetchedAt(), true, e.userMessage());
            }
            return new ContentResult(null, null, false, e.userMessage());
        } catch (Exception e) {
            log.warn("Saving problem content failed: {}", e.getClass().getSimpleName());
            return new ContentResult(savedContent, saved == null ? null : saved.getFetchedAt(), savedContent != null,
                    "The problem statement could not be loaded.");
        }
    }

    private Content decode(String payload) {
        try {
            return objectMapper.readValue(payload, Content.class);
        } catch (Exception e) {
            return null;
        }
    }

    /** Links similar problems that are in the catalog to their detail pages. */
    private Content withCatalogLinks(Content c) {
        if (c.similar() == null || c.similar().isEmpty()) return c;
        List<String> slugs = c.similar().stream().map(Similar::slug).filter(Objects::nonNull).toList();
        Map<String, Long> ids = problemRepository.findByPlatformAndSlugIn(c.source(), slugs).stream()
                .collect(Collectors.toMap(Problem::getSlug, Problem::getId, (a, b) -> a));
        List<Similar> similar = c.similar().stream()
                .map(s -> new Similar(s.title(), s.slug(), s.difficulty(), s.url(), ids.get(s.slug())))
                .toList();
        return new Content(c.source(), c.number(), c.title(), c.difficulty(), c.html(), c.topics(), c.companies(),
                c.hints(), c.stats(), similar, c.snippets(), c.exampleTestcases(), c.inputFormat(), c.constraints(),
                c.expectedTime(), c.expectedSpace(), c.minutesToSolve(), c.articles(), c.problemType(), c.paidOnly(),
                c.author());
    }

}
