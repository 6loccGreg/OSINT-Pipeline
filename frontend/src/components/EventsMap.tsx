import { useEffect, useRef } from 'react';
import maplibregl from 'maplibre-gl';
import 'maplibre-gl/dist/maplibre-gl.css';
import type { DensityFeatureCollection, GeoJsonFeatureCollection } from '../api/types';

interface EventsMapProps {
  geojson: GeoJsonFeatureCollection | null;
  density: DensityFeatureCollection | null;
  showHeatmap: boolean;
  selectedEventId: number | null;
  onSelectEvent: (eventId: number) => void;
}

const OSM_RASTER_STYLE: maplibregl.StyleSpecification = {
  version: 8,
  sources: {
    osm: {
      type: 'raster',
      tiles: ['https://tile.openstreetmap.org/{z}/{x}/{y}.png'],
      tileSize: 256,
      attribution: '&copy; OpenStreetMap contributors',
    },
  },
  layers: [
    {
      id: 'osm-layer',
      type: 'raster',
      source: 'osm',
    },
  ],
};

export function EventsMap({ geojson, density, showHeatmap, selectedEventId, onSelectEvent }: EventsMapProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<maplibregl.Map | null>(null);
  const onSelectRef = useRef(onSelectEvent);
  onSelectRef.current = onSelectEvent;

  useEffect(() => {
    if (!containerRef.current || mapRef.current) return;

    const map = new maplibregl.Map({
      container: containerRef.current,
      style: OSM_RASTER_STYLE,
      center: [34.0, 49.0],
      zoom: 5,
    });
    map.addControl(new maplibregl.NavigationControl(), 'top-right');

    map.on('load', () => {
      map.addSource('density', {
        type: 'geojson',
        data: { type: 'FeatureCollection', features: [] },
      });

      map.addLayer({
        id: 'events-heatmap',
        type: 'heatmap',
        source: 'density',
        layout: { visibility: 'none' },
        paint: {
          'heatmap-weight': ['interpolate', ['linear'], ['get', 'signalCount'], 1, 0.3, 10, 1],
          'heatmap-radius': 35,
          'heatmap-opacity': 0.75,
        },
      });

      map.addSource('events', {
        type: 'geojson',
        data: { type: 'FeatureCollection', features: [] },
      });

      map.addLayer({
        id: 'events-halo',
        type: 'circle',
        source: 'events',
        paint: {
          'circle-radius': ['interpolate', ['linear'], ['get', 'signalCount'], 1, 12, 10, 24],
          'circle-color': '#ef4444',
          'circle-opacity': 0.22,
        },
      });

      map.addLayer({
        id: 'events-points',
        type: 'circle',
        source: 'events',
        paint: {
          'circle-radius': ['interpolate', ['linear'], ['get', 'signalCount'], 1, 6, 10, 14],
          'circle-color': [
            'match',
            ['get', 'eventType'],
            'AIRSTRIKE', '#ef4444',
            'SHELLING', '#f97316',
            'ARMED_CLASH', '#dc2626',
            'SANCTIONS', '#3b82f6',
            'DIPLOMATIC_MEETING', '#10b981',
            'CYBER_ATTACK', '#a855f7',
            '#eab308',
          ],
          'circle-stroke-width': 2,
          'circle-stroke-color': '#f8fafc',
        },
      });

      map.on('click', 'events-points', (e) => {
        const feature = e.features?.[0];
        const rawId = feature?.properties?.id;
        if (rawId !== undefined) {
          onSelectRef.current(Number(rawId));
        }
      });

      map.on('mouseenter', 'events-points', () => {
        map.getCanvas().style.cursor = 'pointer';
      });
      map.on('mouseleave', 'events-points', () => {
        map.getCanvas().style.cursor = '';
      });
    });

    mapRef.current = map;
    return () => {
      map.remove();
      mapRef.current = null;
    };
  }, []);

  useEffect(() => {
    const map = mapRef.current;
    if (!map || !geojson) return;

    const applyData = () => {
      const source = map.getSource('events') as maplibregl.GeoJSONSource | undefined;
      if (!source) return;
      source.setData(geojson);

      if (geojson.features.length > 0 && selectedEventId === null) {
        const bounds = new maplibregl.LngLatBounds();
        for (const f of geojson.features) {
          bounds.extend(f.geometry.coordinates);
        }
        map.fitBounds(bounds, { padding: 60, maxZoom: 9, duration: 500 });
      }
    };

    if (map.isStyleLoaded()) {
      applyData();
    } else {
      map.once('load', applyData);
    }
  }, [geojson, selectedEventId]);

  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;

    const applyDensity = () => {
      const src = map.getSource('density') as maplibregl.GeoJSONSource | undefined;
      if (src && density) {
        src.setData(density);
      }
      if (map.getLayer('events-heatmap')) {
        map.setLayoutProperty('events-heatmap', 'visibility', showHeatmap ? 'visible' : 'none');
      }
    };

    if (map.isStyleLoaded()) {
      applyDensity();
    } else {
      map.once('load', applyDensity);
    }
  }, [density, showHeatmap]);

  return <div ref={containerRef} className="map-canvas" />;
}
