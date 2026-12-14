package com.algorecall.problems;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * The full statement of a catalog problem, fetched from its site and kept so the detail page also
 * works offline. {@code payload} is a serialized {@link ProblemDetailDtos.Content}.
 */
@Entity
@Table(name = "problem_contents")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProblemContent {

    @Id
    @Column(name = "problem_id")
    private Long problemId;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String payload;

    @Column(nullable = false)
    private LocalDateTime fetchedAt;
}
