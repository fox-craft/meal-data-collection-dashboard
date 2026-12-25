/** Categorical palette derived from the ICCA brand (brown, ochre) plus landscape greens and blues. */
export const SERIES = ['#7A2E14', '#C8902E', '#4E7D3A', '#2F5D7C', '#9A4A2A', '#5B4A8B', '#8C9A3C', '#B5654A', '#3F8A8C', '#A37B4F', '#6B6B6B', '#D4A85A'];
export const colorFor = (i: number) => SERIES[i % SERIES.length];
export const BRAND = { brown: '#3D0C02', ochre: '#C8902E', green: '#4E7D3A', light: '#F3E9E4' };
