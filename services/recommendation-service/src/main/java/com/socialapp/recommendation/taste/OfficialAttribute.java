package com.socialapp.recommendation.taste;

/**
 * An official attribute and the share of PUBLISHED reviews of its category that rated it platform-wide:
 * the prior the user's own behaviour is compared with.
 */
public record OfficialAttribute(String attributeId, String categoryId, double platformSelectionRate) {}
