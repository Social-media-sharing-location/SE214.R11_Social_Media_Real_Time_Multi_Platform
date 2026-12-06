package com.socialapp.recommendation.analysis;

import com.socialapp.recommendation.ai.EmbeddingProvider;
import com.socialapp.recommendation.entity.CanonicalAspect;
import com.socialapp.recommendation.repository.CanonicalAspectRepository;
import com.socialapp.recommendation.taste.Vectors;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Maps the many ways people name the same thing onto one canonical aspect, so "ổ điện" and "ổ cắm" count together.
 *
 * <p>Flow for a free aspect label:
 * <ol>
 *   <li>same normalized label (NFC, trimmed, spaces collapsed, lower case) already canonical: reuse it, no AI call;</li>
 *   <li>otherwise embed the label and compare with the canonical free aspects: cosine similarity at or above
 *       {@value #MERGE_THRESHOLD} merges into the closest one;</li>
 *   <li>otherwise create a new canonical aspect that keeps this label and embedding.</li>
 * </ol>
 * Official attributes never go through similarity: their key is the attribute id (Invariant 8.3-7).
 *
 * <p>Uniqueness: the database enforces a UNIQUE normalized label for free aspects. Two concurrent requests that
 * both miss step 1 race on the insert; the loser catches the violation and reads the winner's row, so "nhạc" can
 * never exist twice (a duplicate would split one real interest across two keys). Creation is "insert or get".
 */
@Component
@RequiredArgsConstructor
public class AspectCanonicalizer {

    /** Similarity at which two labels are considered the same thing. */
    static final double MERGE_THRESHOLD = 0.85;

    private final CanonicalAspectRepository aspects;
    private final EmbeddingProvider embeddings;

    /** Official attribute: the canonical key is the attribute id itself. Insert-or-get, never throws on a race. */
    public String officialKey(String attributeId, String attributeName) {
        if (!aspects.existsById(attributeId)) {
            try {
                aspects.saveAndFlush(new CanonicalAspect(attributeId, attributeName, null, attributeId, null));
            } catch (DataIntegrityViolationException createdConcurrently) {
                // Another request inserted the same attribute first: that row is exactly what we wanted.
            }
        }
        return attributeId;
    }

    public String freeKey(String label) {
        String normalized = AspectLabels.normalize(label);
        var sameLabel = aspects.findByNormalizedLabel(normalized);
        if (sameLabel.isPresent()) {
            return sameLabel.get().getKey();
        }
        double[] embedding = embeddings.embed(label);
        CanonicalAspect closest = null;
        double bestSimilarity = 0;
        for (CanonicalAspect candidate : aspects.findByOfficialAttributeIdIsNull()) {
            double similarity = Vectors.cosine(embedding, candidate.getLabelEmbedding());
            if (similarity > bestSimilarity) {
                bestSimilarity = similarity;
                closest = candidate;
            }
        }
        if (closest != null && bestSimilarity >= MERGE_THRESHOLD) {
            return closest.getKey();
        }
        String key = "free-" + UUID.randomUUID().toString().substring(0, 8);
        try {
            aspects.saveAndFlush(new CanonicalAspect(key, label.trim(), embedding, null, normalized));
            return key;
        } catch (DataIntegrityViolationException createdConcurrently) {
            return aspects.findByNormalizedLabel(normalized).orElseThrow().getKey();
        }
    }
}
