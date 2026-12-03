// k6 run [-e FLOW=guest-start] scripts/platform/bench-dev-startup.js
import http from 'k6/http';
import { check } from 'k6';

const base = 'http://127.0.0.1:9000';
const flow = __ENV.FLOW || 'csrf';
if (!['csrf', 'guest-start'].includes(flow)) throw new Error('Expected csrf or guest-start');

export const options = {
  scenarios: {
    startup: { executor: 'per-vu-iterations', vus: 4, iterations: 8, maxDuration: '2m' },
  },
  thresholds: { checks: ['rate==1'], iterations: ['count==32'] },
};

export default function () {
  if (flow === 'guest-start') {
    const identity = http.get(base + '/sys/users/current', {
      headers: { Accept: 'application/json' }, redirects: 0, timeout: '15s',
      responseCallback: http.expectedStatuses(401),
    });
    if (!check(identity, { 'anonymous identity denied': (r) => r.status === 401 })) return;
  }
  const response = http.get(base + '/csrf', { redirects: 0, timeout: '15s' });
  check(response, {
    'valid CSRF response': (r) => r.status === 200 && r.json('parameterName') === '_csrf'
      && typeof r.json('token') === 'string' && r.json('token').length > 0,
  });
}
