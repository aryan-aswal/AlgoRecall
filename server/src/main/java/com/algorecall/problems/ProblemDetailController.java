package com.algorecall.problems;

import com.algorecall.problems.ProblemDetailDtos.Detail;
import com.algorecall.problems.ProblemDetailDtos.GenerateRequest;
import com.algorecall.problems.ProblemDetailDtos.GenerateResponse;
import com.algorecall.problems.ProblemDetailDtos.Note;
import com.algorecall.problems.ProblemDetailDtos.NoteRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

/** The problem detail page: statement, the user's attempts and notes. */
@RestController
@RequestMapping("/api/problems/{id}")
@RequiredArgsConstructor
public class ProblemDetailController {

    private final ProblemDetailService detailService;
    private final ProblemNoteService noteService;

    /** {@code refresh=true} re-reads the statement from the site instead of using the saved copy. */
    @GetMapping("/detail")
    public ResponseEntity<Detail> detail(@PathVariable Long id,
                                         @RequestParam(defaultValue = "false") boolean refresh,
                                         @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(detailService.detail(userDetails.getUsername(), id, refresh));
    }

    @GetMapping("/note")
    public ResponseEntity<Note> note(@PathVariable Long id, @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(noteService.get(userDetails.getUsername(), id));
    }

    @PutMapping("/note")
    public ResponseEntity<Note> saveNote(@PathVariable Long id, @Valid @RequestBody NoteRequest request,
                                         @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(noteService.save(userDetails.getUsername(), id, request.content()));
    }

    /** AI-written notes from the user's explanation. Does not save them. */
    @PostMapping("/note/generate")
    public ResponseEntity<GenerateResponse> generate(@PathVariable Long id, @Valid @RequestBody GenerateRequest request,
                                                     @AuthenticationPrincipal UserDetails userDetails) {
        return ResponseEntity.ok(noteService.generate(userDetails.getUsername(), id, request));
    }
}
