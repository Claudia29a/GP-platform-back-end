package nl.carebridge.account.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** User story nr 11: the new address and the current password. */
public record ChangeEmailRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 64) String password) {
}
