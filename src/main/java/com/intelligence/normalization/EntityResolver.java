package com.intelligence.normalization;

import com.intelligence.domain.EntityAlias;
import com.intelligence.domain.EntityRecord;
import com.intelligence.repository.EntityAliasRepository;
import com.intelligence.repository.EntityRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class EntityResolver {
    private final EntityAliasRepository aliasRepository;
    private final EntityRepository entityRepository;
    private final int autoLinkThreshold;
    private final int unresolvedThreshold;

    public EntityResolver(EntityAliasRepository aliasRepository,
                          EntityRepository entityRepository,
                          @Value("${normalization.entity.auto-link-threshold:85}") int autoLinkThreshold,
                          @Value("${normalization.entity.unresolved-threshold:50}") int unresolvedThreshold) {
        this.aliasRepository = aliasRepository;
        this.entityRepository = entityRepository;
        this.autoLinkThreshold = autoLinkThreshold;
        this.unresolvedThreshold = unresolvedThreshold;
        if (unresolvedThreshold < 0 || autoLinkThreshold > 100
                || unresolvedThreshold > autoLinkThreshold) {
            throw new IllegalArgumentException("Entity resolution thresholds must satisfy 0 <= unresolved <= auto-link <= 100");
        }
    }

    public Resolution resolve(String surfaceForm) {
        String normalizedSurface = normalize(surfaceForm);
        if (normalizedSurface.isEmpty()) {
            return Resolution.noMatch();
        }

        // Fast path: indexed case-insensitive exact lookup via idx_alias_lower before full fuzzy scan
        List<EntityAlias> exactAliasRows = aliasRepository.findByLowerAlias(normalizedSurface);
        if (!exactAliasRows.isEmpty()) {
            List<Long> exactIds = exactAliasRows.stream()
                    .map(EntityAlias::getEntityId)
                    .distinct()
                    .sorted()
                    .toList();
            Map<Long, EntityRecord> exactEntities = new HashMap<>();
            for (EntityRecord entity : entityRepository.findAllById(exactIds)) {
                exactEntities.put(entity.getId(), entity);
            }
            List<ScoredEntity> exactMatches = exactIds.stream()
                    .map(exactEntities::get)
                    .filter(entity -> entity != null)
                    .map(entity -> new ScoredEntity(entity, 100))
                    .toList();
            if (exactMatches.size() == 1) {
                return Resolution.resolved(exactMatches.get(0).entity(), 100, "ALIAS_EXACT");
            }
            if (exactMatches.size() > 1) {
                return Resolution.unresolved(toCandidates(exactMatches));
            }
        }

        List<EntityAlias> aliases = aliasRepository.findAll();
        Collection<Long> ids = aliases.stream().map(EntityAlias::getEntityId).distinct().toList();
        Map<Long, EntityRecord> entities = new HashMap<>();
        for (EntityRecord entity : entityRepository.findAllById(ids)) {
            entities.put(entity.getId(), entity);
        }

        Map<Long, ScoredEntity> bestScores = new HashMap<>();
        Set<Long> exactEntityIds = new HashSet<>();
        for (EntityAlias alias : aliases) {
            EntityRecord entity = entities.get(alias.getEntityId());
            if (entity == null) {
                continue;
            }
            String normalizedAlias = normalize(alias.getAlias());
            boolean exact = normalizedSurface.equals(normalizedAlias);
            int score = exact ? 100 : similarity(normalizedSurface, normalizedAlias);
            if (exact) {
                exactEntityIds.add(entity.getId());
            }
            ScoredEntity current = bestScores.get(entity.getId());
            if (current == null || score > current.score()) {
                bestScores.put(entity.getId(), new ScoredEntity(entity, score));
            }
        }

        List<ScoredEntity> exactMatches = bestScores.values().stream()
                .filter(candidate -> exactEntityIds.contains(candidate.entity().getId()))
                .sorted(Comparator.comparing(candidate -> candidate.entity().getId()))
                .toList();
        if (exactMatches.size() == 1) {
            ScoredEntity match = exactMatches.get(0);
            return Resolution.resolved(match.entity(), 100, "ALIAS_EXACT");
        }
        if (exactMatches.size() > 1) {
            return Resolution.unresolved(toCandidates(exactMatches));
        }

        List<ScoredEntity> candidates = bestScores.values().stream()
                .filter(candidate -> candidate.score() >= unresolvedThreshold)
                .sorted(Comparator.comparingInt(ScoredEntity::score).reversed()
                        .thenComparing(candidate -> candidate.entity().getId()))
                .toList();
        List<ScoredEntity> autoMatches = candidates.stream()
                .filter(candidate -> candidate.score() >= autoLinkThreshold)
                .toList();
        if (autoMatches.size() == 1) {
            ScoredEntity match = autoMatches.get(0);
            return Resolution.resolved(match.entity(), match.score(), "ALIAS_FUZZY");
        }
        return candidates.isEmpty()
                ? Resolution.noMatch()
                : Resolution.unresolved(toCandidates(candidates));
    }

    private static List<Candidate> toCandidates(List<ScoredEntity> matches) {
        return matches.stream()
                .map(match -> new Candidate(match.entity().getId(),
                        match.entity().getCanonicalName(), match.score()))
                .toList();
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
                .strip()
                .toLowerCase(Locale.ROOT);
    }

    private static int similarity(String left, String right) {
        int[] leftCodePoints = left.codePoints().toArray();
        int[] rightCodePoints = right.codePoints().toArray();
        int maxLength = Math.max(leftCodePoints.length, rightCodePoints.length);
        if (maxLength == 0) {
            return 100;
        }
        int distance = levenshteinDistance(leftCodePoints, rightCodePoints);
        return (int) Math.round((1.0 - (double) distance / maxLength) * 100);
    }

    private static int levenshteinDistance(int[] left, int[] right) {
        int[] previous = new int[right.length + 1];
        int[] current = new int[right.length + 1];
        for (int j = 0; j <= right.length; j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= left.length; i++) {
            current[0] = i;
            for (int j = 1; j <= right.length; j++) {
                int substitutionCost = left[i - 1] == right[j - 1] ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1),
                        previous[j - 1] + substitutionCost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[right.length];
    }

    private record ScoredEntity(EntityRecord entity, int score) {}

    public record Candidate(Long id, String name, int score) {}

    public record Resolution(EntityRecord entity, int confidence, String method, List<Candidate> candidates) {
        public boolean isResolved() {
            return entity != null;
        }

        public boolean isUnresolved() {
            return !candidates.isEmpty();
        }

        private static Resolution resolved(EntityRecord entity, int confidence, String method) {
            return new Resolution(entity, confidence, method, List.of());
        }

        private static Resolution unresolved(List<Candidate> candidates) {
            return new Resolution(null, 0, null, List.copyOf(candidates));
        }

        private static Resolution noMatch() {
            return new Resolution(null, 0, null, List.of());
        }
    }
}
