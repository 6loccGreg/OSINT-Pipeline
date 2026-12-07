package com.intelligence.normalization;

import com.intelligence.domain.Place;
import com.intelligence.domain.NormalizationTypes.PlaceType;
import com.intelligence.domain.NormalizationTypes.Precision;
import com.intelligence.repository.PlaceRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

@Service
public class PlaceResolver {
    private final PlaceRepository placeRepository;
    private final JdbcTemplate jdbcTemplate;

    public PlaceResolver(PlaceRepository placeRepository, JdbcTemplate jdbcTemplate) {
        this.placeRepository = placeRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    public Resolution resolve(String surfaceForm, String countryHint) {
        List<Place> matches = placeRepository.findGazetteerMatches(surfaceForm);
        String countryCode = countryCode(countryHint);
        if (countryCode != null) {
            matches = matches.stream()
                    .filter(place -> countryCode.equalsIgnoreCase(place.getCountryCode()))
                    .toList();
        }

        List<Candidate> candidates = matches.stream()
                .map(place -> new Candidate(place.getId(), place.getName(), 100))
                .toList();
        if (matches.size() != 1) {
            return new Resolution(null, false, candidates);
        }

        Place match = matches.get(0);
        Boolean pointFeature = jdbcTemplate.queryForObject(
                "SELECT coalesce(ST_GeometryType(geom::geometry) = 'ST_Point', false) FROM place WHERE id = ?",
                Boolean.class,
                match.getId());
        return new Resolution(match, Boolean.TRUE.equals(pointFeature), candidates);
    }

    public static Precision precisionFor(String precisionHint, PlaceType placeType, boolean pointFeature) {
        if ("SITE".equals(precisionHint)) {
            return pointFeature ? Precision.EXACT : Precision.SETTLEMENT;
        }
        return switch (precisionHint == null ? "UNKNOWN" : precisionHint) {
            case "SETTLEMENT" -> Precision.SETTLEMENT;
            case "REGION" -> Precision.REGION;
            case "COUNTRY" -> Precision.COUNTRY;
            default -> switch (placeType) {
                case COUNTRY -> Precision.COUNTRY;
                case ADMIN1, ADMIN2 -> Precision.REGION;
                default -> pointFeature ? Precision.EXACT : Precision.SETTLEMENT;
            };
        };
    }

    private static String countryCode(String countryHint) {
        if (countryHint == null || !countryHint.strip().matches("(?i)[a-z]{2}")) {
            return null;
        }
        return countryHint.strip().toUpperCase(Locale.ROOT);
    }

    public record Candidate(Long id, String name, int score) {}

    public record Resolution(Place place, boolean pointFeature, List<Candidate> candidates) {
        public boolean isResolved() {
            return place != null;
        }
    }
}
