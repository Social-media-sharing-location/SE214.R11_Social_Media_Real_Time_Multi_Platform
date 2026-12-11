package com.socialapp.post.dto;

import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/** Verified catalog limits for a group visit. Null revokes a previously verified fact. */
public record OutingVenueFacts(@Positive Integer capacity, Boolean wheelchairAccessible,
                              @PositiveOrZero Integer maxSpendPerPerson) {}
