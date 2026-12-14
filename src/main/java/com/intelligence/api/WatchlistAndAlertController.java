package com.intelligence.api;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.intelligence.api.ApiDtos.PageResponse;
import com.intelligence.api.WatchlistAndAlertApiService.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api")
public class WatchlistAndAlertController {
    private final WatchlistAndAlertApiService service;

    public WatchlistAndAlertController(WatchlistAndAlertApiService service) {
        this.service = service;
    }

    @GetMapping("/watchlists")
    public List<WatchlistItem> listWatchlists() {
        return service.listWatchlists();
    }

    @PostMapping("/watchlists")
    @ResponseStatus(HttpStatus.CREATED)
    public WatchlistItem createWatchlist(@RequestBody CreateWatchlistRequest request) {
        return service.createWatchlist(request);
    }

    @PatchMapping("/watchlists/{id}")
    public WatchlistItem updateWatchlist(@PathVariable Long id, @RequestBody UpdateWatchlistRequest request) {
        return service.updateWatchlist(id, request);
    }

    @GetMapping("/alerts")
    public PageResponse<AlertItem> listAlerts(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long watchlistId,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset
    ) {
        return service.listAlerts(status, watchlistId, limit, offset);
    }

    @PatchMapping("/alerts/{id}")
    public AlertItem updateAlert(@PathVariable Long id, @RequestBody UpdateAlertRequest request) {
        return service.updateAlert(id, request);
    }

    @GetMapping(value = "/map/density.geojson", produces = "application/geo+json")
    public ObjectNode getDensityGeoJson(@RequestParam(required = false) Double cellDegrees) {
        return service.getDensityGeoJson(cellDegrees);
    }
}
