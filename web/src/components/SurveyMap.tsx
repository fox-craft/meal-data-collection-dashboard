'use client';
import { useEffect, useRef } from 'react';
import type * as GeoJSON from 'geojson';
import type { Map as MlMap, GeoJSONSource, MapLayerMouseEvent, StyleSpecification } from 'maplibre-gl';
import type { PointCollection } from '@/lib/types';
import { BRAND } from '@/lib/palette';

/**
 * Map of survey responses with clustering (MapLibre GL). Points are coloured by survey; clusters show counts.
 * Basemap: NEXT_PUBLIC_MAP_STYLE (a MapLibre style URL), default OpenFreeMap Positron.
 * Optional area boundaries: NEXT_PUBLIC_BOUNDARIES_URL (GeoJSON), drawn as outlines.
 */
const STYLE = process.env.NEXT_PUBLIC_MAP_STYLE || 'https://tiles.openfreemap.org/styles/positron';
const BOUNDARIES = process.env.NEXT_PUBLIC_BOUNDARIES_URL;
const BLANK: StyleSpecification = { version: 8, sources: {}, layers: [{ id: 'bg', type: 'background', paint: { 'background-color': '#EFE9E1' } }] };
const ISIOLO: [number, number, number, number] = [36.9, -0.1, 39.6, 1.9];

export default function SurveyMap({ data, colors, tall = false }: { data?: PointCollection; colors: Record<string, string>; tall?: boolean }) {
  const el = useRef<HTMLDivElement>(null);
  const map = useRef<MlMap | null>(null);
  const ready = useRef(false);
  const latest = useRef<{ data?: PointCollection; colors: Record<string, string> }>({ data, colors });
  latest.current = { data, colors };

  useEffect(() => {
    let cancelled = false;
    (async () => {
      const ml = await import('maplibre-gl');
      if (cancelled || !el.current) return;
      ml.setWorkerUrl('/maplibre/maplibre-gl-worker.mjs');   // see scripts/copy-maplibre-worker.mjs
      const m = new ml.Map({ container: el.current, style: STYLE === 'blank' ? BLANK : STYLE, bounds: ISIOLO, attributionControl: { compact: true } });
      map.current = m;
      m.addControl(new ml.NavigationControl({ showCompass: false }), 'top-right');
      m.addControl(new ml.ScaleControl({ unit: 'metric' }), 'bottom-left');
      m.on('load', () => {
        if (BOUNDARIES) {
          m.addSource('boundaries', { type: 'geojson', data: BOUNDARIES });
          m.addLayer({ id: 'boundaries-line', type: 'line', source: 'boundaries', paint: { 'line-color': BRAND.green, 'line-width': 1.5 } });
        }
        m.addSource('points', { type: 'geojson', data: { type: 'FeatureCollection', features: [] }, cluster: true, clusterRadius: 40, clusterMaxZoom: 12 });
        m.addLayer({
          id: 'clusters', type: 'circle', source: 'points', filter: ['has', 'point_count'],
          paint: {
            'circle-color': ['step', ['get', 'point_count'], '#C8902E', 25, '#9A4A2A', 100, BRAND.brown],
            'circle-radius': ['step', ['get', 'point_count'], 14, 25, 19, 100, 25],
            'circle-stroke-width': 2, 'circle-stroke-color': '#fff', 'circle-opacity': 0.9,
          },
        });
        if (m.getStyle().glyphs) m.addLayer({   // count labels need a style with fonts
          id: 'cluster-count', type: 'symbol', source: 'points', filter: ['has', 'point_count'],
          layout: { 'text-field': ['get', 'point_count_abbreviated'], 'text-size': 12, 'text-font': ['Noto Sans Bold'] },
          paint: { 'text-color': '#fff' },
        });
        m.addLayer({ id: 'point', type: 'circle', source: 'points', filter: ['!', ['has', 'point_count']],
          paint: { 'circle-radius': 6, 'circle-color': '#888', 'circle-stroke-width': 1.5, 'circle-stroke-color': '#fff' } });

        m.on('click', 'clusters', async (e: MapLayerMouseEvent) => {
          const f = e.features?.[0];
          if (!f) return;
          const src = m.getSource('points') as GeoJSONSource;
          const zoom = await src.getClusterExpansionZoom(f.properties.cluster_id);
          m.easeTo({ center: (f.geometry as GeoJSON.Point).coordinates as [number, number], zoom });
        });
        m.on('click', 'point', (e: MapLayerMouseEvent) => {
          const f = e.features?.[0];
          if (!f) return;
          const p = f.properties as Record<string, string | boolean>;
          const esc = (s: unknown) => String(s ?? '').replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]!));
          new ml.Popup({ closeButton: true, maxWidth: '280px' })
            .setLngLat((f.geometry as GeoJSON.Point).coordinates as [number, number])
            .setHTML(`<b>${esc(p.surveyName)}</b><br/>${esc(p.date)} · ${esc(p.unit || 'Not recorded')}`
              + (p.label && p.value ? `<br/>${esc(p.label)}: <b>${esc(p.value)}</b>` : '')
              + (String(p.masked) === 'true' ? `<br/><span style="color:#A33A2A">Location generalised (${esc(p.maskedReason)})</span>` : ''))
            .addTo(m);
        });
        for (const l of ['clusters', 'point']) {
          m.on('mouseenter', l, () => (m.getCanvas().style.cursor = 'pointer'));
          m.on('mouseleave', l, () => (m.getCanvas().style.cursor = ''));
        }
        ready.current = true;
        update(m, latest.current.data, latest.current.colors, true);
      });
    })();
    return () => { cancelled = true; ready.current = false; map.current?.remove(); map.current = null; };
  }, []);

  useEffect(() => {
    if (map.current && ready.current) update(map.current, data, colors, true);
  }, [data, colors]);

  return <div ref={el} className={`mapbox ${tall ? 'tall' : ''}`} />;
}

function update(m: MlMap, data: PointCollection | undefined, colors: Record<string, string>, fit: boolean) {
  const src = m.getSource('points') as GeoJSONSource | undefined;
  if (!src) return;
  src.setData((data ?? { type: 'FeatureCollection', features: [] }) as GeoJSON.FeatureCollection);
  const entries = Object.entries(colors);
  m.setPaintProperty('point', 'circle-color',
    entries.length ? ['match', ['get', 'survey'], ...entries.flat(), '#888'] as never : '#888');
  if (fit && data?.features.length) {
    let [w, s, e, n] = [180, 90, -180, -90];
    data.features.forEach(f => { const [x, y] = f.geometry.coordinates; w = Math.min(w, x); e = Math.max(e, x); s = Math.min(s, y); n = Math.max(n, y); });
    if (e - w < 0.02) { w -= 0.05; e += 0.05; s -= 0.05; n += 0.05; }
    m.fitBounds([w, s, e, n], { padding: 40, maxZoom: 12, duration: 600 });
  }
}
