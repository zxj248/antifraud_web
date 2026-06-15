package org.myitcode.antifraud_web.dto.req;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RegisterRequest {

    @NotBlank(message = "username is required")
    @Size(min = 3, max = 50, message = "username length must be 3-50 characters")
    private String username;

    @NotBlank(message = "password is required")
    @Size(min = 6, max = 72, message = "password length must be 6-72 characters")
    private String password;

    @Size(max = 100, message = "realName length must be <= 100 characters")
    private String realName;

    @Pattern(regexp = "^$|^1[3-9]\\d{9}$", message = "phone format is invalid")
    private String phone;

    @Pattern(regexp = "^$|^1[3-9]\\d{9}$", message = "guardianPhone format is invalid")
    private String guardianPhone;

    @Min(value = 0, message = "scoreGreed must be >= 0")
    @Max(value = 100, message = "scoreGreed must be <= 100")
    private Integer scoreGreed;

    @Min(value = 0, message = "scoreFear must be >= 0")
    @Max(value = 100, message = "scoreFear must be <= 100")
    private Integer scoreFear;

    @Min(value = 0, message = "scoreVanity must be >= 0")
    @Max(value = 100, message = "scoreVanity must be <= 100")
    private Integer scoreVanity;

    @Min(value = 0, message = "scoreLoneliness must be >= 0")
    @Max(value = 100, message = "scoreLoneliness must be <= 100")
    private Integer scoreLoneliness;

    @Min(value = 0, message = "scoreCredulity must be >= 0")
    @Max(value = 100, message = "scoreCredulity must be <= 100")
    private Integer scoreCredulity;
}
