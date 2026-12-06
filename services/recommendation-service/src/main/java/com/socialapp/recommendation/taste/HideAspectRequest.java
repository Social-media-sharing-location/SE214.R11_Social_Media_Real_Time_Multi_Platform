package com.socialapp.recommendation.taste;

import jakarta.validation.constraints.NotNull;

public record HideAspectRequest(@NotNull Boolean hidden) {}
