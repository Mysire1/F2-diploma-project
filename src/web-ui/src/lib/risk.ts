import { formatBp } from './money';
import type { RatingClass, RegionRisk, RiskProfileType } from './types';

export const NEAR_COMBAT_KM = 50;
export const SAFE_DISTANCE_KM = 200;
export const MINED_ALERT_BP = 1_000;
export const WEATHER_ALERT_BP = 2_000;

export interface RiskAlert {
  kind: 'combat' | 'war' | 'mines' | 'weather';
  tone: 'danger' | 'warning';
  title: string;
  text: string;
}

export function riskAlerts(risk: RegionRisk | undefined): RiskAlert[] {
  if (!risk) {
    return [];
  }
  const alerts: RiskAlert[] = [];
  const km = risk.distanceToCombatZoneKm;
  if (km === 0) {
    alerts.push({
      kind: 'combat',
      tone: 'danger',
      title: 'Регіон у зоні бойових дій',
      text: 'Бойові дії тривають у самому регіоні.',
    });
  } else if (km < NEAR_COMBAT_KM) {
    alerts.push({
      kind: 'combat',
      tone: 'danger',
      title: 'Поруч із зоною бойових дій',
      text: `Приблизно ${km} км до зони бойових дій.`,
    });
  } else if (km < SAFE_DISTANCE_KM) {
    alerts.push({
      kind: 'war',
      tone: 'warning',
      title: 'Підвищений воєнний ризик',
      text: `Приблизно ${km} км до зони бойових дій.`,
    });
  }
  if (risk.minedAreaShareBp >= MINED_ALERT_BP) {
    alerts.push({
      kind: 'mines',
      tone: 'danger',
      title: 'Ризик замінування',
      text: `Потенційно заміновано ${formatBp(risk.minedAreaShareBp)} угідь регіону.`,
    });
  }
  if (risk.adverseWeatherProbabilityBp >= WEATHER_ALERT_BP) {
    alerts.push({
      kind: 'weather',
      tone: 'warning',
      title: 'Погодний ризик',
      text: `Імовірність несприятливого сезону ${formatBp(risk.adverseWeatherProbabilityBp)}.`,
    });
  }
  return alerts;
}

export const ALLOWED_RATINGS: Record<RiskProfileType, RatingClass[]> = {
  CONSERVATIVE: ['A'],
  MODERATE: ['A', 'B'],
  AGGRESSIVE: ['A', 'B', 'C'],
};

export function fitsProfile(profile: RiskProfileType, rating: RatingClass): boolean {
  return ALLOWED_RATINGS[profile].includes(rating);
}
