package com.algorecall.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "notifications", indexes = {@Index(name = "idx_notif_scheduled_sent", columnList = "scheduled_time,sent")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String message;

    @Column(nullable = false)
    private LocalDateTime scheduledTime;

    /** The in-app page the reminder opens, e.g. "/?tab=revisions". Null = Today. */
    @Column(length = 200)
    private String link;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Type type;

    @Column(nullable = false)
    @Builder.Default
    private Boolean sent = false;

    @CreationTimestamp
    @Column(updatable = false)
    private LocalDateTime createdAt;

    public enum Type {
        /** Email was removed; legacy rows are expired unsent. */
        @Deprecated
        EMAIL,
        /** A study reminder, shown by the macOS app as a system notification. */
        PUSH,
        /**
         * SMS support was removed. Kept only so existing rows with type "SMS" still load
         * (the column is an @Enumerated(STRING)); never create notifications of this type.
         */
        @Deprecated
        SMS
    }
}
