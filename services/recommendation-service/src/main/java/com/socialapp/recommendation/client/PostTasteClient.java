package com.socialapp.recommendation.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Read-only link to post-service, which owns Place/Review/Attribute data (D-06). Never used to write. */
@FeignClient(name = "post-service", contextId = "recommendationPostTasteClient")
public interface PostTasteClient {

    @GetMapping("/internal/reviews/taste-input")
    ReviewTasteInput tasteInput(@RequestParam("authorId") String authorId);
}
