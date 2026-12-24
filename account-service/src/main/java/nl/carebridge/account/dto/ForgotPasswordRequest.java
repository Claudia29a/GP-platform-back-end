package nl.carebridge.account.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** User story nr 12: the address of the account whose password was forgotten. */
public record ForgotPasswordRequest(@NotBlank @Email @Size(max = 320) String email) {
}
