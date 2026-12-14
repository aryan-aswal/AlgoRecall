package com.algorecall.problems;

import com.algorecall.exception.NotFoundException;
import com.algorecall.mapper.ProblemMapper;
import com.algorecall.model.Problem;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.StudyPlan;
import com.algorecall.model.StudyPlanProblem;
import com.algorecall.model.User;
import com.algorecall.problems.ProblemDetailDtos.Content;
import com.algorecall.problems.ProblemDetailDtos.Detail;
import com.algorecall.problems.ProblemDetailDtos.Similar;
import com.algorecall.problems.ProblemDetailDtos.Stats;
import com.algorecall.profiles.ProfileFetchException;
import com.algorecall.repository.ProblemRepository;
import com.algorecall.repository.RevisionScheduleRepository;
import com.algorecall.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ProblemDetailServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC);
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ProblemRepository problems;
    private ProblemContentRepository contents;
    private RevisionScheduleRepository revisions;
    private ProblemContentClient client;
    private ProblemDetailService service;
    private final User user = User.builder().id(1L).username("me").build();

    @BeforeEach
    void setUp() {
        problems = mock(ProblemRepository.class);
        contents = mock(ProblemContentRepository.class);
        revisions = mock(RevisionScheduleRepository.class);
        client = mock(ProblemContentClient.class);
        UserRepository users = mock(UserRepository.class);
        when(users.findByUsername("me")).thenReturn(Optional.of(user));
        when(revisions.findByUserIdAndProblemIdFetched(any(), any())).thenReturn(List.of());
        when(problems.findByPlatformAndSlugIn(anyString(), any())).thenReturn(List.of());
        service = new ProblemDetailService(problems, contents, revisions, users, client, new ProblemMapper(),
                objectMapper, CLOCK);
    }

    private Problem problem(String platform, String slug, String url) {
        Problem p = Problem.builder().id(7L).title("Two Sum").problemNumber(1).platform(platform).slug(slug).url(url)
                .difficulty(Problem.Difficulty.EASY).build();
        when(problems.findById(7L)).thenReturn(Optional.of(p));
        return p;
    }

    static Content content(String title, List<Similar> similar) {
        return new Content("LEETCODE", "1", title, "EASY", "<p>Given an array</p>", List.of("Array"), List.of(),
                List.of("Use a hash map"), new Stats(10L, 1L, "1M", "2M", "50%"), similar, List.of(), List.of(),
                null, null, null, null, null, List.of(), null, false, null);
    }

    private void saved(Content c, LocalDateTime at) throws Exception {
        when(contents.findById(7L)).thenReturn(Optional.of(
                new ProblemContent(7L, objectMapper.writeValueAsString(c), at)));
    }

    @Test
    void fetchesAndSavesWhenNothingIsSaved() {
        problem("LEETCODE", "two-sum", null);
        when(contents.findById(7L)).thenReturn(Optional.empty());
        when(client.fetchLeetCode("two-sum")).thenReturn(content("Two Sum", List.of()));

        Detail d = service.detail("me", 7L, false);

        assertThat(d.content().title()).isEqualTo("Two Sum");
        assertThat(d.fetchedAt()).isEqualTo(NOW);
        assertThat(d.stale()).isFalse();
        assertThat(d.problem().getTitle()).isEqualTo("Two Sum");
        ArgumentCaptor<ProblemContent> savedContent = ArgumentCaptor.forClass(ProblemContent.class);
        verify(contents).save(savedContent.capture());
        assertThat(savedContent.getValue().getProblemId()).isEqualTo(7L);
        assertThat(savedContent.getValue().getPayload()).contains("Use a hash map");
    }

    @Test
    void usesTheSavedCopyWhileItIsFresh() throws Exception {
        problem("LEETCODE", "two-sum", null);
        saved(content("Saved", List.of()), NOW.minusDays(2));

        Detail d = service.detail("me", 7L, false);

        assertThat(d.content().title()).isEqualTo("Saved");
        verifyNoInteractions(client);
    }

    @Test
    void refreshRefetchesEvenWhenFresh() throws Exception {
        problem("LEETCODE", "two-sum", null);
        saved(content("Saved", List.of()), NOW.minusDays(2));
        when(client.fetchLeetCode("two-sum")).thenReturn(content("Fetched", List.of()));

        assertThat(service.detail("me", 7L, true).content().title()).isEqualTo("Fetched");
    }

    @Test
    void fallsBackToTheSavedCopyWhenOffline() throws Exception {
        problem("LEETCODE", "two-sum", null);
        saved(content("Saved", List.of()), NOW.minusDays(30));
        when(client.fetchLeetCode("two-sum")).thenThrow(new ProfileFetchException("LeetCode could not be reached."));

        Detail d = service.detail("me", 7L, false);

        assertThat(d.content().title()).isEqualTo("Saved");
        assertThat(d.stale()).isTrue();
        assertThat(d.contentError()).contains("could not be reached");
        verify(contents, never()).save(any());
    }

    @Test
    void offlineWithNothingSavedReportsTheError() {
        problem("GFG", null, "https://www.geeksforgeeks.org/problems/two-sum/1");
        when(contents.findById(7L)).thenReturn(Optional.empty());
        when(client.fetchGfg("two-sum")).thenThrow(new ProfileFetchException("GeeksforGeeks could not be reached."));

        Detail d = service.detail("me", 7L, false);

        assertThat(d.content()).isNull();
        assertThat(d.contentError()).contains("GeeksforGeeks");
    }

    @Test
    void otherPlatformsHaveNoStatement() {
        problem("CODEFORCES", null, "https://codeforces.com/problemset/problem/1/A");
        when(contents.findById(7L)).thenReturn(Optional.empty());

        Detail d = service.detail("me", 7L, false);

        assertThat(d.content()).isNull();
        assertThat(d.contentError()).isEqualTo(ProblemDetailService.UNSUPPORTED);
        verifyNoInteractions(client);
    }

    @Test
    void linksSimilarProblemsInTheCatalog() {
        problem("LEETCODE", "two-sum", null);
        when(contents.findById(7L)).thenReturn(Optional.empty());
        when(client.fetchLeetCode("two-sum")).thenReturn(content("Two Sum", List.of(
                new Similar("3Sum", "3sum", "MEDIUM", "https://leetcode.com/problems/3sum/", null),
                new Similar("4Sum", "4sum", "MEDIUM", "https://leetcode.com/problems/4sum/", null))));
        when(problems.findByPlatformAndSlugIn(anyString(), any()))
                .thenReturn(List.of(Problem.builder().id(15L).slug("3sum").build()));

        Detail d = service.detail("me", 7L, false);

        assertThat(d.content().similar()).extracting(Similar::problemId).containsExactly(15L, null);
    }

    @Test
    void includesTheUsersAttemptsWithPlanNames() {
        problem("LEETCODE", "two-sum", null);
        when(contents.findById(7L)).thenReturn(Optional.empty());
        when(client.fetchLeetCode("two-sum")).thenReturn(content("Two Sum", List.of()));
        StudyPlanProblem spp = StudyPlanProblem.builder().studyPlan(StudyPlan.builder().name("Arrays").build()).build();
        RevisionSchedule r = RevisionSchedule.builder().id(3L).revisionNumber(2).scheduledDate(LocalDate.of(2026, 12, 20))
                .status(RevisionSchedule.Status.COMPLETED).completedAt(LocalDate.of(2026, 12, 19)).studyPlanProblem(spp).build();
        when(revisions.findByUserIdAndProblemIdFetched(1L, 7L)).thenReturn(List.of(r));

        Detail d = service.detail("me", 7L, false);

        assertThat(d.schedule()).singleElement().satisfies(s -> {
            assertThat(s.revisionNumber()).isEqualTo(2);
            assertThat(s.status()).isEqualTo("COMPLETED");
            assertThat(s.planName()).isEqualTo("Arrays");
        });
    }

    @Test
    void unknownProblemIs404() {
        when(problems.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.detail("me", 99L, false)).isInstanceOf(NotFoundException.class);
    }
}
