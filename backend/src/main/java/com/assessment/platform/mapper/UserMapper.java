package com.assessment.platform.mapper;

import com.assessment.platform.dto.AuthDtos;
import com.assessment.platform.entity.User;
import org.springframework.stereotype.Component;

@Component
public class UserMapper {

    public AuthDtos.UserResponse toResponse(User user) {
        return new AuthDtos.UserResponse(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                user.getStatus(),
                user.isMustChangePassword(),
                user.getCreatedAt(),
                user.getUpdatedAt());
    }
}
