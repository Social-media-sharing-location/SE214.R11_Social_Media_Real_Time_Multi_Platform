package com.socialapp.fanpage.dto;

import com.socialapp.fanpage.entity.AdminRole;
import jakarta.validation.constraints.NotBlank;

public record TransferOwnerRequest(
        @NotBlank String newOwnerUserId,
        AdminRole demotePreviousOwnerTo,
        String reason
) {
}
