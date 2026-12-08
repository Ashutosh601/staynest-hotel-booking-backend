package com.ashutosh.airBnbApp.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class SignUpRequestDto {
    @NotBlank @Email @Size(max = 320) private String email;
    @NotBlank @Size(min = 12, max = 72) private String password;
    @NotBlank @Size(max = 120) private String name;
}
