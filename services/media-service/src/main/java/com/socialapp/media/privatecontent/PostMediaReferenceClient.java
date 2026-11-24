package com.socialapp.media.privatecontent;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Points Posts that still hold a legacy public media URL at the protected API URL. */
@FeignClient(name = "post-service", contextId = "postMediaReferences")
public interface PostMediaReferenceClient {
    @PostMapping("/internal/posts/media-references")
    int rewrite(@RequestParam("from") String from, @RequestParam("to") String to);
}
