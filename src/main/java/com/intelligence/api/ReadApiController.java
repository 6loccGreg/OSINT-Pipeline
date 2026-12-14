package com.intelligence.api;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.intelligence.api.ApiDtos.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

@RestController
@RequestMapping("/api")
public class ReadApiController {
    private final ReadApiService readApiService;

    public ReadApiController(ReadApiService readApiService) {
        this.readApiService = readApiService;
    }

    @GetMapping("/events")
    public PageResponse<EventSummary> listEvents(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(required = false) Long entityId,
            @RequestParam(required = false) String bbox,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset
    ) {
        return readApiService.listEvents(status, eventType, from, to, entityId, bbox, limit, offset);
    }

    @GetMapping("/events/{id}")
    public EventDetail getEvent(@PathVariable Long id) {
        return readApiService.getEventDetail(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found: " + id));
    }

    @GetMapping(value = "/map/events.geojson", produces = "application/geo+json")
    public ObjectNode getEventsGeoJson(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(required = false) Long entityId,
            @RequestParam(required = false) String bbox
    ) {
        return readApiService.getEventsGeoJson(status, eventType, from, to, entityId, bbox);
    }

    @GetMapping("/signals")
    public PageResponse<SignalSummary> listSignals(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Long channelId,
            @RequestParam(required = false) Integer minThreat,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset
    ) {
        return readApiService.listSignals(category, channelId, minThreat, from, to, q, limit, offset);
    }

    @GetMapping("/signals/{id}")
    public SignalDetail getSignal(@PathVariable Long id) {
        return readApiService.getSignalDetail(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Signal not found: " + id));
    }

    @GetMapping("/entities")
    public PageResponse<EntitySummary> listEntities(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset
    ) {
        return readApiService.listEntities(type, q, limit, offset);
    }

    @GetMapping("/entities/{id}")
    public EntityDetail getEntity(@PathVariable Long id) {
        return readApiService.getEntityDetail(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Entity not found: " + id));
    }
}
