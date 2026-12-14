package com.algorecall.dto;

import lombok.*;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserResponse {

    private Long id;
    private String username;
    private String email;
    private String phoneNumber;
    private String displayName;
    private String avatarColor;
    private String role;
    private LocalDateTime createdAt;
}
