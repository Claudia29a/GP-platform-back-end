package nl.carebridge.account.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** User story nr 12: the emailed code and the new password, with the same rules as at sign-up. */
public record ResetPasswordRequest(
		@NotBlank @Email @Size(max = 320) String email,
		@NotBlank @Pattern(regexp = "\\d{6}") String code,
		@NotBlank
		@Size(min = PasswordRules.MIN_LENGTH, max = PasswordRules.MAX_LENGTH, message = "must be 8 to 64 characters")
		@Pattern(regexp = PasswordRules.HAS_CAPITAL, message = "must contain a capital letter")
		@Pattern(regexp = PasswordRules.HAS_NUMBER, message = "must contain a number")
		String password) {
}
