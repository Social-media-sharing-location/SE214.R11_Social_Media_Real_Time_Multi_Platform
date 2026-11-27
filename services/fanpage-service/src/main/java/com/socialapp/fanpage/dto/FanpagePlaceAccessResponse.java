package com.socialapp.fanpage.dto;

public record FanpagePlaceAccessResponse(
        boolean officialForPlace,
        boolean manager,
        String fanpageName
) {
    public FanpagePlaceAccessResponse(boolean officialForPlace, boolean manager) {
        this(officialForPlace, manager, null);
    }
}
