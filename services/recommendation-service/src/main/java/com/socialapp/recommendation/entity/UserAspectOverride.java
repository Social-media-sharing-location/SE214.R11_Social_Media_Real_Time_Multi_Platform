package com.socialapp.recommendation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The user's "Không đúng" correction for one aspect of their own profile. */
@Entity
@Table(name = "user_aspect_override")
@IdClass(UserAspectOverrideId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class UserAspectOverride {

    @Id
    private String userId;

    @Id
    @Column(name = "aspect_key")
    private String aspectKey;

    private boolean hidden;
}
