package com.intelligence.normalization;

import com.intelligence.domain.Place;
import com.intelligence.domain.NormalizationTypes.PlaceType;
import com.intelligence.domain.NormalizationTypes.Precision;
import com.intelligence.repository.PlaceRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class PlaceResolver {
    private static final Map<String, String> COUNTRY_NAME_TO_CODE = buildCountryNameMap();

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

    static String countryCode(String countryHint) {
        if (countryHint == null || countryHint.isBlank()) {
            return null;
        }
        String trimmed = countryHint.strip();
        String mapped = COUNTRY_NAME_TO_CODE.get(trimmed.toLowerCase(Locale.ROOT));
        if (mapped != null) {
            return mapped;
        }
        if (trimmed.matches("(?i)[a-z]{2}")) {
            return trimmed.toUpperCase(Locale.ROOT);
        }
        return null;
    }

    private static Map<String, String> buildCountryNameMap() {
        Map<String, String> map = new HashMap<>();
        for (String iso : Locale.getISOCountries()) {
            String englishName = new Locale("", iso).getDisplayCountry(Locale.ENGLISH);
            if (!englishName.isBlank()) {
                map.put(englishName.toLowerCase(Locale.ROOT), iso);
            }
        }
        map.put("russian federation", "RU");
        map.put("usa", "US");
        map.put("u.s.", "US");
        map.put("u.s.a.", "US");
        map.put("uk", "GB");
        map.put("u.k.", "GB");
        map.put("britain", "GB");
        map.put("great britain", "GB");
        return Map.copyOf(map);
    }

    public record Candidate(Long id, String name, int score) {}

    public record Resolution(Place place, boolean pointFeature, List<Candidate> candidates) {
        public boolean isResolved() {
            return place != null;
        }
    }
}
