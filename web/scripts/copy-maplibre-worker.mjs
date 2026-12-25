// MapLibre GL 6 runs its worker from a separate ES module. Bundlers do not emit it (or the shared chunk it imports),
// so both are served as static files from public/maplibre/. Runs before `dev` and `build`.
import { copyFileSync, mkdirSync } from 'node:fs';

const from = new URL('../node_modules/maplibre-gl/dist/', import.meta.url);
const to = new URL('../public/maplibre/', import.meta.url);
mkdirSync(to, { recursive: true });
for (const file of ['maplibre-gl-worker.mjs', 'maplibre-gl-shared.mjs']) copyFileSync(new URL(file, from), new URL(file, to));
