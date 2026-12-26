import type { ReactNode } from 'react';
import { PIPELINE, STATUS_LABELS } from '../lib/labels';
import type { RiskAlert } from '../lib/risk';
import type { CampaignStatus, RatingClass } from '../lib/types';

export type Tone = 'neutral' | 'accent' | 'ok' | 'warning' | 'danger';

export function Badge({ tone = 'neutral', children }: { tone?: Tone; children: ReactNode }) {
  return <span className={`badge badge-${tone}`}>{children}</span>;
}

const STATUS_TONES: Record<CampaignStatus, Tone> = {
  DRAFT: 'neutral',
  FUNDRAISING: 'accent',
  ESCROW: 'warning',
  STAGES_IN_PROGRESS: 'warning',
  SALES: 'accent',
  DISTRIBUTION: 'accent',
  COMPLETED: 'ok',
  CANCELLED: 'danger',
};

export function StatusBadge({ status }: { status: CampaignStatus }) {
  return <Badge tone={STATUS_TONES[status]}>{STATUS_LABELS[status]}</Badge>;
}

export function RatingBadge({ rating }: { rating: RatingClass | undefined }) {
  return (
    <span className={`rating rating-${rating ?? 'none'}`} title={rating ? `Рейтинг ${rating}` : 'Рейтинг ще не визначено'}>
      {rating ?? '–'}
    </span>
  );
}

export function ProgressBar({ value, max, label }: { value: number; max: number; label: string }) {
  const percent = max > 0 ? Math.min(100, Math.floor((value * 100) / max)) : 0;
  return (
    <div className="progress" role="progressbar" aria-valuenow={percent} aria-valuemin={0} aria-valuemax={100} aria-label={label}>
      <span style={{ width: `${percent}%` }} />
    </div>
  );
}

export function Stat({ label, value, hint }: { label: string; value: ReactNode; hint?: ReactNode }) {
  return (
    <div className="stat">
      <span className="stat-label">{label}</span>
      <strong className="stat-value">{value}</strong>
      {hint && <span className="muted">{hint}</span>}
    </div>
  );
}

export function RiskTags({ alerts }: { alerts: RiskAlert[] }) {
  if (alerts.length === 0) {
    return null;
  }
  return (
    <span className="tags">
      {alerts.map((a) => (
        <Badge key={a.kind} tone={a.tone}>
          {a.title}
        </Badge>
      ))}
    </span>
  );
}

export function Notice({ tone, title, children }: { tone: Tone; title?: string; children?: ReactNode }) {
  return (
    <div className={`notice notice-${tone}`} role={tone === 'danger' ? 'alert' : 'status'}>
      {title && <strong>{title}</strong>}
      {children && <div>{children}</div>}
    </div>
  );
}

export function ErrorNotice({ message }: { message: string | null }) {
  return message ? <Notice tone="danger">{message}</Notice> : null;
}

export function Loading() {
  return <p className="muted">Завантаження…</p>;
}

export function Empty({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="empty">
      <strong>{title}</strong>
      {children && <div className="muted">{children}</div>}
    </div>
  );
}

export function PageHead({ title, lead, actions }: { title: string; lead?: ReactNode; actions?: ReactNode }) {
  return (
    <div className="page-head">
      <div>
        <h1>{title}</h1>
        {lead && <p className="lead">{lead}</p>}
      </div>
      {actions && <div className="row">{actions}</div>}
    </div>
  );
}

export function Pipeline({ status }: { status: CampaignStatus }) {
  if (status === 'CANCELLED') {
    return <StatusBadge status={status} />;
  }
  const current = PIPELINE.indexOf(status);
  return (
    <ol className="pipeline">
      {PIPELINE.map((step, index) => (
        <li
          key={step}
          className={index < current ? 'done' : index === current ? 'current' : ''}
          aria-current={index === current ? 'step' : undefined}
        >
          {STATUS_LABELS[step]}
        </li>
      ))}
    </ol>
  );
}

export function Field({ label, hint, children }: { label: string; hint?: ReactNode; children: ReactNode }) {
  return (
    <label className="field">
      <span>{label}</span>
      {children}
      {hint && <small className="muted">{hint}</small>}
    </label>
  );
}
