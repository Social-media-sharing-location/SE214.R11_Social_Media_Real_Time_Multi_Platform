package com.socialapp.recommendation.entity;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class UserAspectOverrideId implements Serializable {
    private String userId;
    private String aspectKey;
}
