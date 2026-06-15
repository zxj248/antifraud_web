package org.myitcode.antifraud_web.dto.req;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class LoginRequest {
    @NotBlank(message = "username is required")
    @Size(max = 50, message = "username length must be <= 50 characters")
    private String username;

    @NotBlank(message = "password is required")
    @Size(max = 72, message = "password length must be <= 72 characters")
    private String password;
}
