package com.algorecall.problems;

import com.algorecall.ai.AiPrompts;
import com.algorecall.ai.AiSettings;
import com.algorecall.ai.AiStudyPlanService;
import com.algorecall.ai.LlmClient;
import com.algorecall.exception.BadRequestException;
import com.algorecall.model.Problem;
import com.algorecall.model.User;
import com.algorecall.problems.ProblemDetailDtos.Content;
import com.algorecall.problems.ProblemDetailDtos.GenerateRequest;
import com.algorecall.problems.ProblemDetailDtos.GenerateResponse;
import com.algorecall.problems.ProblemDetailDtos.Note;
import com.algorecall.problems.ProblemDetailDtos.Snippet;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The user's notes for a problem, and AI-written notes from the user's own explanation. */
@Service
@RequiredArgsConstructor
public class ProblemNoteService {

    static final int MAX_STATEMENT_CHARS = 8000;
    static final String DEFAULT_LANGUAGE = "C++";
    /** Display name → LeetCode langSlug, for picking the function signature. */
    static final Map<String, String> LANG_SLUGS = Map.ofEntries(
            Map.entry("c++", "cpp"), Map.entry("java", "java"), Map.entry("python", "python3"),
            Map.entry("javascript", "javascript"), Map.entry("typescript", "typescript"), Map.entry("go", "golang"),
            Map.entry("c#", "csharp"), Map.entry("kotlin", "kotlin"), Map.entry("rust", "rust"),
            Map.entry("swift", "swift"), Map.entry("c", "c"));

    private final ProblemNoteRepository noteRepository;
    private final ProblemDetailService detailService;
    private final AiStudyPlanService aiService;
    private final LlmClient llmClient;

    @Transactional(readOnly = true)
    public Note get(String username, Long problemId) {
        User user = detailService.loadUser(username);
        detailService.loadProblem(problemId);
        return noteRepository.findByUserIdAndProblemId(user.getId(), problemId)
                .map(n -> new Note(n.getContent(), n.getUpdatedAt()))
                .orElse(new Note("", null));
    }

    @Transactional
    public Note save(String username, Long problemId, String content) {
        User user = detailService.loadUser(username);
        Problem problem = detailService.loadProblem(problemId);
        String text = content == null ? "" : content;
        ProblemNote note = noteRepository.findByUserIdAndProblemId(user.getId(), problemId)
                .orElseGet(() -> ProblemNote.builder().user(user).problem(problem).build());
        note.setContent(text);
        ProblemNote saved = noteRepository.saveAndFlush(note);
        return new Note(saved.getContent(), saved.getUpdatedAt());
    }

    /** Writes notes with the user's AI provider. Saves nothing: the page shows the result for the user to keep. */
    public GenerateResponse generate(String username, Long problemId, GenerateRequest request) {
        AiSettings settings = aiService.settingsFor(username);
        if (!settings.configured()) {
            throw new BadRequestException("Set up an AI provider in Settings first");
        }
        Problem problem = detailService.loadProblem(problemId);
        Content content = detailService.contentForPrompt(problem);
        List<String> languages = request.languages() == null ? List.of() : request.languages().stream()
                .filter(l -> l != null && !l.isBlank()).map(String::strip).distinct().toList();
        if (languages.isEmpty()) languages = List.of(DEFAULT_LANGUAGE);
        Map<String, String> signatures = new java.util.LinkedHashMap<>();
        for (String language : languages) {
            signatures.put(language, content == null ? null : signature(content.snippets(), language));
        }

        String userPrompt = AiPrompts.notesUser(
                problemLine(problem, content),
                problem.getUrl(),
                content != null && content.topics() != null && !content.topics().isEmpty()
                        ? content.topics() : splitTags(problem.getTopicTags()),
                content == null ? null : truncate(htmlToText(content.html()), MAX_STATEMENT_CHARS),
                content == null ? null : content.constraints(),
                signatures,
                request.explanation(),
                request.currentNotes());

        JsonNode reply = llmClient.completeJson(settings, AiPrompts.NOTES_SYSTEM, userPrompt, LlmClient.Effort.MEDIUM);
        String markdown = reply.path("markdown").asText("").strip();
        if (markdown.isEmpty()) {
            throw new BadRequestException("The AI returned no notes. Try again.");
        }
        return new GenerateResponse(markdown);
    }

    static String problemLine(Problem p, Content c) {
        String platform = "GFG".equalsIgnoreCase(p.getPlatform()) ? "GeeksforGeeks"
                : "LEETCODE".equalsIgnoreCase(p.getPlatform()) ? "LeetCode" : p.getPlatform();
        String number = p.getProblemNumber() != null ? "#" + p.getProblemNumber() + " " : "";
        String difficulty = p.getDifficulty() != null ? " (" + p.getDifficulty().name().toLowerCase(Locale.ROOT) + ")"
                : c != null && c.difficulty() != null ? " (" + c.difficulty().toLowerCase(Locale.ROOT) + ")" : "";
        return (platform == null ? "" : platform + " ") + number + p.getTitle() + difficulty;
    }

    /** The site's starter code for the language, if it has one. */
    static String signature(List<Snippet> snippets, String language) {
        if (snippets == null || snippets.isEmpty()) return null;
        String lang = language.toLowerCase(Locale.ROOT);
        String slug = LANG_SLUGS.getOrDefault(lang, lang);
        return snippets.stream()
                .filter(s -> slug.equalsIgnoreCase(s.langSlug()) || lang.equalsIgnoreCase(s.lang()))
                .map(Snippet::code)
                .findFirst().orElse(null);
    }

    /** Statement HTML to plain text, keeping paragraph and list breaks. */
    static String htmlToText(String html) {
        if (html == null || html.isBlank()) return null;
        var doc = Jsoup.parse(html);
        doc.outputSettings().prettyPrint(false);
        // text() collapses whitespace, so line breaks are marked with a literal "\n" and restored afterwards.
        doc.select("pre").forEach(pre -> pre.text(pre.wholeText().replace("\n", "\\n")));
        doc.select("br").before("\\n");
        doc.select("p, li, pre, div").before("\\n");
        doc.select("li").prepend("- ");
        doc.select("sup").prepend("^");
        String text = doc.text().replace("\\n", "\n");
        return text.replaceAll("[ \\t\\x0B\\f\\r]+", " ").replaceAll(" *\n *", "\n").replaceAll("\n{3,}", "\n\n").strip();
    }

    private static List<String> splitTags(String tags) {
        if (tags == null || tags.isBlank()) return List.of();
        return java.util.Arrays.stream(tags.split(",")).map(String::trim).filter(t -> !t.isEmpty()).toList();
    }

    private static String truncate(String s, int max) {
        if (s == null || s.length() <= max) return s;
        return s.substring(0, max) + "…";
    }
}
