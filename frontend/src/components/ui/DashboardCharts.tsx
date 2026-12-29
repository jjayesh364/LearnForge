import type { ReactNode } from 'react';
import { cn } from '../../lib/cn';

export function DetailList({
  items,
  className,
}: {
  items: Array<{ id?: string; label: ReactNode; value: ReactNode }>;
  className?: string;
}) {
  return (
    <div className={cn('divide-y divide-[var(--line)]', className)}>
      {items.map((item, idx) => (
        <div
          key={item.id ?? idx}
          className="flex items-center justify-between gap-3 py-2.5 text-[11px] first:pt-1 last:pb-0"
        >
          <span className="min-w-0 truncate text-[var(--muted)]">{item.label}</span>
          <span className="shrink-0 font-semibold text-[var(--ink)]">{item.value}</span>
        </div>
      ))}
    </div>
  );
}

export function ProgressRow({
  label,
  valueText,
  percent,
  color = '#8b6bf6',
  className,
}: {
  label: ReactNode;
  valueText: ReactNode;
  percent: number;
  color?: string;
  className?: string;
}) {
  const clamped = Math.max(0, Math.min(100, Math.round(percent)));
  return (
    <div className={cn('my-3', className)}>
      <div className="flex items-center justify-between gap-2 text-[11px]">
        <span className="truncate font-semibold text-[var(--ink)]">{label}</span>
        <span className="shrink-0 font-mono text-[var(--muted)]">{valueText}</span>
      </div>
      <div className="mt-2 h-[7px] w-full overflow-hidden rounded-[8px] bg-[var(--soft)]">
        <div
          className="h-full rounded-[8px] transition-all duration-300"
          style={{ width: `${clamped}%`, backgroundColor: color }}
        />
      </div>
    </div>
  );
}

export function SparklineAreaChart({
  points,
  labels,
  secondaryPoints,
  height = 160,
}: {
  points: number[];
  labels: string[];
  secondaryPoints?: number[];
  height?: number;
}) {
  const safePoints = points.length >= 2 ? points : [0, ...points, 0];
  const allVals = [...safePoints, ...(secondaryPoints ?? [])];
  const maxVal = Math.max(10, ...allVals);
  const w = 600;
  const h = 170;
  const padTop = 18;
  const padBottom = 16;
  const usableH = h - padTop - padBottom;

  const toCoords = (vals: number[]) =>
    vals.map((v, idx) => {
      const x = vals.length === 1 ? w / 2 : (idx / (vals.length - 1)) * w;
      const y = padTop + usableH - (Math.max(0, v) / maxVal) * usableH;
      return { x, y };
    });

  const buildSmoothPath = (coords: Array<{ x: number; y: number }>) => {
    if (coords.length === 0) return '';
    if (coords.length === 1) return `M${coords[0].x} ${coords[0].y}`;
    let d = `M${coords[0].x.toFixed(1)} ${coords[0].y.toFixed(1)}`;
    for (let i = 1; i < coords.length; i++) {
      const prev = coords[i - 1];
      const curr = coords[i];
      const cx = ((prev.x + curr.x) / 2).toFixed(1);
      d += ` C${cx} ${prev.y.toFixed(1)}, ${cx} ${curr.y.toFixed(1)}, ${curr.x.toFixed(1)} ${curr.y.toFixed(1)}`;
    }
    return d;
  };

  const primaryCoords = toCoords(safePoints);
  const primaryPath = buildSmoothPath(primaryCoords);
  const areaPath = `${primaryPath} L${w} ${h} L0 ${h} Z`;
  const secondaryPath =
    secondaryPoints && secondaryPoints.length >= 2 ? buildSmoothPath(toCoords(secondaryPoints)) : null;

  const yTicks = [maxVal, Math.round(maxVal * 0.66), Math.round(maxVal * 0.33), 0];

  return (
    <div>
      <div className="flex items-stretch gap-2.5" style={{ height }}>
        <div className="flex flex-col justify-between py-2 text-[9px] text-[var(--muted)]">
          {yTicks.map((tick, idx) => (
            <span key={idx}>{tick}</span>
          ))}
        </div>
        <svg viewBox={`0 0 ${w} ${h}`} preserveAspectRatio="none" className="h-full w-full overflow-visible">
          <g stroke="var(--line)" strokeDasharray="3 4">
            <path d={`M0 20H${w}M0 65H${w}M0 110H${w}M0 155H${w}`} />
          </g>
          <path d={areaPath} fill="#7954ed" opacity="0.1" />
          <path d={primaryPath} fill="none" stroke="#7954ed" strokeWidth="3" />
          {secondaryPath ? (
            <path d={secondaryPath} fill="none" stroke="#8bc6b4" strokeWidth="2.5" />
          ) : null}
        </svg>
      </div>
      {labels.length > 0 ? (
        <div className="mt-1.5 flex justify-between pl-6 text-[9px] text-[var(--muted)]">
          {labels.map((label, idx) => (
            <span key={`${label}-${idx}`}>{label}</span>
          ))}
        </div>
      ) : null}
    </div>
  );
}

export function MiniBarChart({
  bars,
}: {
  bars: Array<{ label: string; value: number }>;
}) {
  const maxVal = Math.max(1, ...bars.map((b) => b.value));
  return (
    <div className="flex h-[150px] items-end justify-around gap-3 px-2 pt-3">
      {bars.map((bar, idx) => {
        const px = Math.max(12, Math.round((bar.value / maxVal) * 105));
        return (
          <div key={`${bar.label}-${idx}`} className="flex flex-col items-center gap-2 text-[10px] text-[var(--muted)]">
            <div
              className="w-5 rounded-t-[5px] bg-[#8c70ee] transition-all duration-300"
              style={{ height: `${px}px` }}
              title={`${bar.label}: ${bar.value}`}
            />
            <span>{bar.label}</span>
          </div>
        );
      })}
    </div>
  );
}
