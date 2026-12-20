package com.txnflow.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ReviewDecisionRequest(@NotBlank @Pattern(regexp = "(?i)APPROVED|REJECTED") String decision,
                                    @NotBlank @Size(max = 500) String note) { }
