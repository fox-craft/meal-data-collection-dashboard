'use client';
import {
  ResponsiveContainer, BarChart, Bar, XAxis, YAxis, Tooltip, CartesianGrid, Legend, LineChart, Line, AreaChart, Area,
} from 'recharts';
import { colorFor, BRAND } from '@/lib/palette';
import { compact, fmt, monthLabel, monthName } from '@/lib/format';

const axis = { fontSize: 11, fill: '#7A6A62' };
const grid = <CartesianGrid stroke="#F0E6DF" vertical={false} />;
const tip = { contentStyle: { borderRadius: 8, border: '1px solid #E6DDD6', fontSize: 12 } };

/** Responses per month stacked by survey. rows: {period, survey, count}; names: uid -> name */
export function StackedMonthly({ rows, names, colors = {}, height = 300 }: { rows: { period: string; survey: string; count: number }[]; names: Record<string, string>; colors?: Record<string, string>; height?: number }) {
  const totals: Record<string, number> = {};
  rows.forEach(r => (totals[r.survey] = (totals[r.survey] ?? 0) + r.count));
  const keys = Object.keys(totals).sort((a, b) => totals[b] - totals[a]);
  const top = keys.slice(0, 7), other = new Set(keys.slice(7));
  const byMonth: Record<string, Record<string, number | string>> = {};
  rows.forEach(r => {
    const m = (byMonth[r.period] ??= { period: r.period });
    const k = other.has(r.survey) ? 'Other surveys' : r.survey;
    m[k] = ((m[k] as number) ?? 0) + r.count;
  });
  const data = Object.values(byMonth).sort((a, b) => String(a.period).localeCompare(String(b.period)));
  const series = [...top, ...(other.size ? ['Other surveys'] : [])];
  if (!data.length) return <Empty />;
  return (
    <ResponsiveContainer width="100%" height={height}>
      <BarChart data={data} margin={{ top: 6, right: 8, left: -10, bottom: 0 }}>
        {grid}
        <XAxis dataKey="period" tickFormatter={monthLabel} tick={axis} minTickGap={14} />
        <YAxis tick={axis} tickFormatter={compact} allowDecimals={false} />
        <Tooltip {...tip} labelFormatter={l => monthLabel(String(l))} formatter={(v, n) => [fmt(Number(v)), names[String(n)] ?? n]} />
        <Legend formatter={v => <span style={{ fontSize: 11, color: '#4A3A33' }}>{names[v] ?? v}</span>} />
        {series.map((k, i) => <Bar key={k} dataKey={k} stackId="a" fill={colors[k] ?? (k === 'Other surveys' ? '#B8AAA2' : colorFor(i))} maxBarSize={38} />)}
      </BarChart>
    </ResponsiveContainer>
  );
}

export function SimpleBars({ data, x, y, color = BRAND.ochre, height = 260, horizontal = false, format = fmt }:
  { data: Record<string, unknown>[]; x: string; y: string; color?: string; height?: number; horizontal?: boolean; format?: (n: number) => string }) {
  if (!data.length) return <Empty />;
  if (horizontal) {
    const h = Math.max(height, data.length * 26 + 30);
    return (
      <ResponsiveContainer width="100%" height={h}>
        <BarChart data={data} layout="vertical" margin={{ top: 0, right: 34, left: 4, bottom: 0 }}>
          <XAxis type="number" tick={axis} tickFormatter={compact} hide />
          <YAxis type="category" dataKey={x} tick={axis} width={160} interval={0} tickFormatter={(v: string) => (String(v).length > 26 ? `${String(v).slice(0, 25)}…` : String(v))} />
          <Tooltip {...tip} formatter={v => format(Number(v))} />
          <Bar dataKey={y} fill={color} radius={[0, 4, 4, 0]} maxBarSize={18} label={{ position: 'right', fontSize: 11, fill: '#4A3A33', formatter: (v: unknown) => format(Number(v)) }} />
        </BarChart>
      </ResponsiveContainer>
    );
  }
  return (
    <ResponsiveContainer width="100%" height={height}>
      <BarChart data={data} margin={{ top: 16, right: 8, left: -10, bottom: 0 }}>
        {grid}
        <XAxis dataKey={x} tick={axis} />
        <YAxis tick={axis} tickFormatter={compact} allowDecimals={false} />
        <Tooltip {...tip} formatter={v => format(Number(v))} />
        <Bar dataKey={y} fill={color} radius={[4, 4, 0, 0]} maxBarSize={48} label={{ position: 'top', fontSize: 11, fill: '#4A3A33', formatter: (v: unknown) => compact(Number(v)) }} />
      </BarChart>
    </ResponsiveContainer>
  );
}

export function MonthlyBars({ data, color = BRAND.ochre, height = 260, format = fmt }: { data: { period: string; value: number }[]; color?: string; height?: number; format?: (n: number) => string }) {
  if (!data.length) return <Empty />;
  return (
    <ResponsiveContainer width="100%" height={height}>
      <BarChart data={data} margin={{ top: 6, right: 8, left: -10, bottom: 0 }}>
        {grid}
        <XAxis dataKey="period" tickFormatter={monthLabel} tick={axis} minTickGap={14} />
        <YAxis tick={axis} tickFormatter={compact} />
        <Tooltip {...tip} labelFormatter={l => monthLabel(String(l))} formatter={v => format(Number(v))} />
        <Bar dataKey="value" fill={color} radius={[3, 3, 0, 0]} maxBarSize={34} />
      </BarChart>
    </ResponsiveContainer>
  );
}

/** Same month across years: one line per year, x = Jan..Dec. */
export function YearComparison({ data, height = 280, format = fmt, cumulative = false }: { data: { period: string; value: number }[]; height?: number; format?: (n: number) => string; cumulative?: boolean }) {
  const years = Array.from(new Set(data.map(d => d.period.slice(0, 4)))).sort();
  if (!years.length) return <Empty />;
  const rows = Array.from({ length: 12 }, (_, m) => ({ month: monthName(m) } as Record<string, number | string | null>));
  years.forEach(y => {
    let run = 0;
    for (let m = 0; m < 12; m++) {
      const hit = data.find(d => d.period.startsWith(`${y}-${String(m + 1).padStart(2, '0')}`));
      const v = hit ? hit.value : 0;
      run += v;
      const future = new Date(Number(y), m, 1) > new Date();
      rows[m][y] = future ? null : cumulative ? run : v;
    }
  });
  return (
    <ResponsiveContainer width="100%" height={height}>
      <LineChart data={rows} margin={{ top: 6, right: 12, left: -10, bottom: 0 }}>
        {grid}
        <XAxis dataKey="month" tick={axis} />
        <YAxis tick={axis} tickFormatter={compact} />
        <Tooltip {...tip} formatter={(v, n) => [v === null ? '—' : format(Number(v)), n]} />
        <Legend formatter={v => <span style={{ fontSize: 11 }}>{v}</span>} />
        {years.map((y, i) => (
          <Line key={y} dataKey={y} type="monotone" stroke={colorFor(years.length - 1 - i)} strokeWidth={i === years.length - 1 ? 3 : 2}
                dot={{ r: 2.5 }} connectNulls={false} />
        ))}
      </LineChart>
    </ResponsiveContainer>
  );
}

export function DailyArea({ data, height = 140 }: { data: { day: string; count: number }[]; height?: number }) {
  if (!data.length) return <Empty />;
  return (
    <ResponsiveContainer width="100%" height={height}>
      <AreaChart data={data} margin={{ top: 4, right: 6, left: -22, bottom: 0 }}>
        <XAxis dataKey="day" tick={axis} tickFormatter={d => String(d).slice(5)} minTickGap={24} />
        <YAxis tick={axis} allowDecimals={false} />
        <Tooltip {...tip} />
        <Area dataKey="count" name="Responses" stroke={BRAND.brown} fill={BRAND.light} strokeWidth={2} />
      </AreaChart>
    </ResponsiveContainer>
  );
}

export function Empty({ text = 'No data for this selection' }: { text?: string }) {
  return <div className="empty">{text}</div>;
}
