package com.intelligence.domain;

public final class NormalizationTypes {
    private NormalizationTypes() {}

    public enum EntityType {
        PERSON, ORGANIZATION, MILITARY_UNIT, GOVERNMENT_BODY, ARMED_GROUP, WEAPON_SYSTEM,
        VESSEL, AIRCRAFT, FACILITY, LEGISLATION, TREATY, OTHER
    }

    public enum EntityRole {
        ACTOR, TARGET, VICTIM, SOURCE, MENTIONED
    }

    public enum PlaceType {
        COUNTRY, ADMIN1, ADMIN2, CITY, SETTLEMENT, BASE, PORT, AIRPORT,
        BORDER_CROSSING, WATER_BODY, STRAIT, OTHER
    }

    public enum LocationRole {
        EVENT_LOCATION, MENTIONED, ORIGIN, DESTINATION
    }

    public enum Precision {
        EXACT, SETTLEMENT, REGION, COUNTRY
    }

    public enum GeolocationMethod {
        GAZETTEER, ANALYST_VERIFIED, IMAGE_GEOLOC
    }

    public enum MentionKind {
        ENTITY, LOCATION
    }

    public enum MentionStatus {
        PENDING, RESOLVED, REJECTED
    }
}
