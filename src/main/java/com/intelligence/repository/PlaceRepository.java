package com.intelligence.repository;

import com.intelligence.domain.Place;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface PlaceRepository extends JpaRepository<Place, Long> {
    @Query("""
            SELECT p FROM Place p
            WHERE lower(trim(p.name)) = lower(trim(:surfaceForm))
               OR lower(trim(p.nameLocal)) = lower(trim(:surfaceForm))
            """)
    List<Place> findGazetteerMatches(@Param("surfaceForm") String surfaceForm);
}
