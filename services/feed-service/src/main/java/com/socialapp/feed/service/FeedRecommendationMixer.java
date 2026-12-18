package com.socialapp.feed.service;

import java.util.ArrayList;
import java.util.List;

final class FeedRecommendationMixer {
    private FeedRecommendationMixer() {}

    static <T> List<T> mix(List<T> followed, List<T> taste, double ratio) {
        if (ratio <= 0 || taste.isEmpty()) {
            return followed;
        }
        var mixed = new ArrayList<T>(followed.size() + taste.size());
        int f = 0;
        int t = 0;
        while (f < followed.size() && t < taste.size()) {
            int slot = mixed.size() + 1;
            // A taste slot is where floor(slot × ratio) increases, giving slots 4, 7, 10 at 30%.
            boolean tasteSlot = slot > 1 && Math.floor(slot * ratio) > Math.floor((slot - 1) * ratio);
            mixed.add(tasteSlot ? taste.get(t++) : followed.get(f++));
        }
        mixed.addAll(followed.subList(f, followed.size()));
        mixed.addAll(taste.subList(t, taste.size()));
        return mixed;
    }
}
