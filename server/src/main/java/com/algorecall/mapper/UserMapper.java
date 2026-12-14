package com.algorecall.mapper;

import com.algorecall.dto.UserResponse;
import com.algorecall.model.User;
import org.springframework.stereotype.Component;

@Component
public class UserMapper {

    public UserResponse toResponse(User user) {
        return UserResponse.builder()
                .id(user.getId())
                .username(user.getUsername())
                .email(user.getEmail())
                .phoneNumber(user.getPhoneNumber())
                .displayName(user.getDisplayName())
                .avatarColor(user.getAvatarColor())
                .role(user.getRole().name())
                .createdAt(user.getCreatedAt())
                .build();
    }
}
