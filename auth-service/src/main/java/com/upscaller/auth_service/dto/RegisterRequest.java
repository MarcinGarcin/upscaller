package com.upscaller.auth_service.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
    @NotBlank @Size(min = 3, max = 64) @Pattern(regexp = "^[A-Za-z0-9._@+-]+$",
            message = "may contain only letters, digits and . _ @ + -") String username,
    @NotBlank @Size(min = 8, max = 72, message = "must be 8-72 characters") String password,
    @NotBlank @Email @Size(max = 254) String email
) {}