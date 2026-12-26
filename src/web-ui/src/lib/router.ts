import { useEffect, useState } from 'react';

export interface Route {
  name: string;
  params: Record<string, string>;
  query: URLSearchParams;
}

const PATTERNS: Array<[string, RegExp, string[]]> = [
  ['home', /^\/$/, []],
  ['campaigns', /^\/campaigns$/, []],
  ['campaign', /^\/campaigns\/([0-9a-f-]{36})$/, ['campaignId']],
  ['investments', /^\/investments$/, []],
  ['investment', /^\/investments\/([0-9a-f-]{36})$/, ['investmentId']],
  ['instrument', /^\/instruments\/([0-9a-f-]{36})$/, ['instrumentId']],
  ['risk-profile', /^\/risk-profile$/, []],
  ['portfolio', /^\/portfolio$/, []],
  ['issuer', /^\/issuer$/, []],
  ['campaign-new', /^\/issuer\/new$/, []],
  ['distribution', /^\/distributions\/([0-9a-f-]{36})$/, ['distributionId']],
  ['verifier', /^\/verifier$/, []],
  ['admin', /^\/admin$/, []],
];

export function parseRoute(hash: string): Route {
  const raw = hash.replace(/^#/, '') || '/';
  const [path, search = ''] = raw.split('?', 2);
  for (const [name, pattern, keys] of PATTERNS) {
    const match = pattern.exec(path);
    if (match) {
      const params: Record<string, string> = {};
      keys.forEach((key, index) => {
        params[key] = match[index + 1];
      });
      return { name, params, query: new URLSearchParams(search) };
    }
  }
  return { name: 'not-found', params: {}, query: new URLSearchParams(search) };
}

export function navigate(path: string): void {
  window.location.hash = path;
}

export function useRoute(): Route {
  const [route, setRoute] = useState(() => parseRoute(window.location.hash));
  useEffect(() => {
    const onChange = () => setRoute(parseRoute(window.location.hash));
    window.addEventListener('hashchange', onChange);
    return () => window.removeEventListener('hashchange', onChange);
  }, []);
  return route;
}
