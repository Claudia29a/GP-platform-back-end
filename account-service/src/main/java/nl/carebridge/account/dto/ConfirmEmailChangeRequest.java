package nl.carebridge.account.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** User story nr 11: the code that was emailed to the new address. */
public record ConfirmEmailChangeRequest(@NotBlank @Pattern(regexp = "\\d{6}") String code) {
}
