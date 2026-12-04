package com.socialapp.fanpage.dto;

/** Result of preserving the single Official Fanpage association during a Place merge. */
public record FanpagePlaceMergeResult(String officialFanpageId, boolean transferred) {
}
